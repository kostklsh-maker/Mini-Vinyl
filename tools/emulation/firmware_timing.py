#!/usr/bin/env python3
"""Эмуляция прошивки Mini-Vinyl по времени: хватает ли звуку процессора, пока считыватель NFC,
ручка, флеш-память и карта памяти делят ресурсы.

Модель (шаг 0,25 мс, 60 с на сценарий):
  * звук: DMA-буфер I2S на AUDIO_DMA_MS мс; пустой буфер = слышимый провал;
  * основной цикл (ядро 1) декодирует MP3 быстрее реального времени и доливает буфер,
    если сам не стоит: ждёт шину I2C, пишет во флеш или ждёт карту памяти;
  * задача NFC (ядро 0) раз в NFC_PERIOD_MS держит шину: удачное чтение ~8 мс,
    промах — весь таймаут;
  * ручка: опрос кнопки и счётчика по I2C, подсветка раз в 100 мс;
  * пользователь крутит громкость (10 щелчков за секунду) дважды в минуту и нажимает кнопку.

Числа модели — оценки по документации ESP32 и библиотек; см. константы ниже.
Запуск:  python3 firmware_timing.py      → таблица «было / стало» для трёх уровней промахов NFC.
"""
import random

DT = 0.25                     # шаг, мс
SIM_MS = 60_000
AUDIO_DMA_OLD = 23.2          # 8 буферов × 128 кадров при 44,1 кГц (ESP8266Audio по умолчанию)
AUDIO_DMA_NEW = 46.4          # 16 буферов — как в исправленной прошивке
LOOP_SLICE_MS = 1.0           # один вызов mp3->loop() между опросами ручки
DECODE_SPEED = 6.0            # MP3 декодируется в 6 раз быстрее реального времени (~17 % ядра)
NFC_PERIOD_MS = 400
NFC_HIT_MS = 8.0              # шину держит удачное чтение метки
I2C_XFER_MS = 0.6             # одно обращение к ручке при 100 кГц
NVS_WRITE_MS = 25.0           # запись в NVS: кэш флеша выключен, ядро стоит
SD_STALL_MS = 35.0            # редкая задержка карты памяти (внутреннее стирание)
SD_STALL_EVERY_MS = 9_000
SD_BUF_MS = 500.0             # 8 КБ буфера ≈ 0,5 с MP3 128 кбит/с


def simulate(new, p_miss, seed=1):
    rnd = random.Random(seed)
    timeout = 50.0 if new else 120.0
    t = 0.0
    AUDIO_DMA_MS = AUDIO_DMA_NEW if new else AUDIO_DMA_OLD
    dma = AUDIO_DMA_MS
    bus_free_at = 0.0
    next_poll = 0.0
    cpu_busy_until = 0.0      # ядро 1 стоит (флеш, карта, ожидание шины)
    sd_buf = SD_BUF_MS if new else 0.0
    next_sd_stall = SD_STALL_EVERY_MS
    next_btn = next_enc = next_led = 0.0
    vol_sessions = [15_000, 45_000]
    vol_clicks = []
    for s in vol_sessions:
        vol_clicks += [s + 100 * k for k in range(10)]
    vol_clicks.sort()
    pending_save = None
    underruns, dropped, in_gap = 0, 0.0, False
    clicks = [(5_000 + 6_000 * k, rnd.uniform(80, 200)) for k in range(9)]
    seen = [False] * len(clicks)
    while t < SIM_MS:
        # NFC задача держит шину
        if t >= next_poll:
            hold = timeout + 2 if rnd.random() < p_miss else NFC_HIT_MS
            bus_free_at = max(bus_free_at, t) + hold
            next_poll = t + hold + NFC_PERIOD_MS
        bus_busy = t < bus_free_at
        # основной цикл
        if t >= cpu_busy_until:
            # обращения к ручке
            for kind in ("btn", "enc", "led"):
                period = {"btn": 15 if new else LOOP_SLICE_MS + I2C_XFER_MS, "enc": 30, "led": 100}[kind]
                nxt = {"btn": next_btn, "enc": next_enc, "led": next_led}[kind]
                if t >= nxt:
                    if bus_busy and not new:
                        cpu_busy_until = bus_free_at + I2C_XFER_MS          # старый код ждёт шину
                    elif not bus_busy:
                        cpu_busy_until = max(cpu_busy_until, t) + I2C_XFER_MS
                        if kind == "btn":
                            for i, (c0, cl) in enumerate(clicks):
                                if c0 <= t <= c0 + cl:
                                    seen[i] = True
                    if kind == "btn": next_btn = t + period
                    elif kind == "enc": next_enc = t + period
                    else: next_led = t + period
            # громкость → флеш
            while vol_clicks and vol_clicks[0] <= t:
                vol_clicks.pop(0)
                if new:
                    pending_save = t + 2000
                else:
                    cpu_busy_until = max(cpu_busy_until, t) + NVS_WRITE_MS
            if pending_save and t >= pending_save:
                cpu_busy_until = max(cpu_busy_until, t) + NVS_WRITE_MS
                pending_save = None
            # карта памяти
            if t >= next_sd_stall:
                next_sd_stall += SD_STALL_EVERY_MS
                if new and sd_buf > SD_STALL_MS:
                    sd_buf -= SD_STALL_MS                                   # буфер выдержал
                else:
                    cpu_busy_until = max(cpu_busy_until, t) + SD_STALL_MS
        # звук
        if t >= cpu_busy_until:
            dma = min(AUDIO_DMA_MS, dma + DT * DECODE_SPEED)
            if new:
                sd_buf = min(SD_BUF_MS, sd_buf + DT * 4)
        dma -= DT
        if dma <= 0:
            dropped += DT
            if not in_gap:
                underruns += 1
                in_gap = True
            dma = 0
        else:
            in_gap = False
        t += DT
    return underruns, dropped, sum(seen), len(clicks)


def main():
    print("Промахи NFC | версия | провалов звука за минуту | тишины, мс | нажатий поймано")
    for p in (0.0, 0.05, 0.25):
        for new in (False, True):
            u, d, s, n = simulate(new, p)
            print(f"{int(p*100):>10} % | {'стало' if new else 'было ':6} | {u:>24} | {d:>10.0f} | {s}/{n}")


if __name__ == "__main__":
    main()
