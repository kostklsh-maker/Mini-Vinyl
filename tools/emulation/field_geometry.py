#!/usr/bin/env python3
"""Поля и расстояния по 3D-модели: антенна NFC и всё металлическое/излучающее вокруг неё,
длины проводов от ESP32 до модулей. Берёт геометрию из tools/gramophone/gramophone.py.
Запуск: python3 field_geometry.py"""
import math, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "gramophone"))
import numpy as np
import gramophone as g

gh = {k: m for k, t, m, e in g.ghosts()}
def bb(k): return np.array(gh[k].bounding_box())
def centre(k): b = bb(k); return (b[:3] + b[3:]) / 2

ant = bb("e_pn532"); ant_top = ant[5]; cx, cy = g.C
print("== Антенна PN532 (плоскость платы) и что рядом")
disc_z = g.disc_seat()
print(f"  метка над антенной: {disc_z - ant_top:.1f} мм (паспортная дальность PN532 с меткой ~35 мм: 20–50 мм) — запас ×{40/(disc_z-ant_top):.0f}")
ring = bb("e_ring")
print(f"  кольцо WS2812 под антенной: {ant[2] - ring[5]:.1f} мм ниже, Ø{ring[3]-ring[0]:.0f} мм (медь кольца шире платы антенны)")
exc = bb("e_exc")
print(f"  вибродинамик (магнит + сталь): верх на {ant[2] - exc[5]:.1f} мм ниже антенны, сдвиг по центру "
      f"{math.hypot(centre('e_exc')[0]-cx, centre('e_exc')[1]-cy):.0f} мм")
esp = bb("e_esp")
print(f"  ESP32 (Wi-Fi выключен): на {ant[2] - esp[5]:.0f} мм ниже антенны, у левой стенки")
print(f"  винты M3 стакана: на {g.EAR_R:.1f} мм от центра (края платы PN532 ~21 мм) — в стороне от катушки метки")
print(f"  штырёк в центре: Ø{g.P['pin_d']} мм пластик. Если заменить металлом — латунь/медь лучше стали.")

print("\n== Провода от гребёнки ESP32 до модулей (по прямой ×1,4 на изгибы)")
hub = np.array([esp[3], (esp[1] + esp[4]) / 2, (esp[2] + esp[5]) / 2])
for k, name in (("e_pn532", "PN532"), ("e_ring", "кольцо WS2812"), ("e_enc", "ручка M5 (Grove)"), ("e_amp", "усилитель"),
                ("e_dac", "ЦАП"), ("e_sd", "microSD"), ("e_exc", "вибродинамик (от усилителя)")):
    a = centre("e_amp") if k == "e_exc" else hub
    L = np.linalg.norm(centre(k) - a) * 1.4
    need = "10 см" if L < 90 else ("20 см" if L < 180 else "30 см")
    print(f"  {name:<28} ≈{L:4.0f} мм → Dupont {need}")
print("  Провода от деки (PN532, кольцо) идут в основание: нужен запас 12–15 см, чтобы снять корпус.")
