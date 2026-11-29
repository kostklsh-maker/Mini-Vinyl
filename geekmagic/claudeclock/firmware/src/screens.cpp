// Оформление: тёплый тёмный фон, светлый текст, акценты по смыслу.
// Важно: экран нельзя прочитать обратно (нет линии MISO), поэтому у каждого
// сглаженного элемента явно указан цвет фона, на котором он рисуется.
#include "screens.h"
#include <math.h>
#include <stdio.h>
#include <string.h>
#include "fonts.h"

#define RGB(r, g, b) (uint16_t)((((r) & 0xF8) << 8) | (((g) & 0xFC) << 3) | ((b) >> 3))

static const uint16_t BG = RGB(16, 14, 12);
static const uint16_t CARD = RGB(30, 27, 23);
static const uint16_t TRACK = RGB(46, 41, 36);
static const uint16_t INK = RGB(245, 236, 222);
static const uint16_t MUT = RGB(158, 148, 136);
static const uint16_t DIM = RGB(104, 96, 88);
static const uint16_t ACC = RGB(232, 128, 74);    // Claude
static const uint16_t BLUE = RGB(110, 170, 230);
static const uint16_t GREEN = RGB(120, 200, 140);
static const uint16_t VIOLET = RGB(200, 150, 230);
static const uint16_t WARN = RGB(240, 176, 64);
static const uint16_t RED = RGB(240, 90, 74);
static const uint16_t SUN = RGB(255, 200, 80);
static const uint16_t MOON = RGB(225, 220, 200);
static const uint16_t CLOUD = RGB(205, 208, 216);
static const uint16_t CLOUD_DARK = RGB(140, 148, 162);

static const char *WDAY_FULL[] = {"воскресенье", "понедельник", "вторник", "среда", "четверг", "пятница", "суббота"};
static const char *WDAY_SHORT[] = {"Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"};
static const char *MONTH_GEN[] = {"января", "февраля", "марта", "апреля", "мая", "июня", "июля",
                                  "августа", "сентября", "октября", "ноября", "декабря"};

// ------------------------------------------------------------------ текст
static const uint8_t *loaded = nullptr;
static TFT_eSPI *loadedOn = nullptr;

static void useFont(TFT_eSPI &t, const uint8_t *f) {
  if (loaded == f && loadedOn == &t) return;
  if (loaded && loadedOn == &t) t.unloadFont();
  t.loadFont(f);
  loaded = f;
  loadedOn = &t;
}

static void text(TFT_eSPI &t, const uint8_t *f, const char *s, int x, int y, uint8_t datum,
                 uint16_t fg, uint16_t bg, bool fillBg = false) {
  useFont(t, f);
  t.setTextDatum(datum);
  t.setTextColor(fg, bg, fillBg);
  t.drawString(s, x, y);
}

// Строка, которая меняется на месте: перерисовать, только если текст другой.
// Заливка фона у сглаженных шрифтов не стирает место под буквами (хвосты у «р», «у», «д»),
// поэтому поле сначала очищается целиком.
static void textUpdate(TFT_eSPI &t, const uint8_t *f, const char *s, int x, int y, uint8_t datum, uint16_t fg,
                       uint16_t bg, int boxW, char *last, int lastSize) {
  if (!strcmp(last, s)) return;
  useFont(t, f);
  int h = t.fontHeight() + 2;
  int bx = datum % 3 == 1 ? x - boxW / 2 : datum % 3 == 2 ? x - boxW : x;
  int by = datum / 3 == 1 ? y - h / 2 : datum / 3 == 2 ? y - h : y;
  t.fillRect(bx, by - 1, boxW, h + 1, bg);
  text(t, f, s, x, y, datum, fg, bg);
  snprintf(last, lastSize, "%s", s);
}

static int textW(TFT_eSPI &t, const uint8_t *f, const char *s) {
  useFont(t, f);
  return t.textWidth(s);
}

// «+24°» / «−3°»: настоящий минус, а не дефис
static void fmtTemp(float v, char *out, int size, bool sign = true) {
  int r = (int)lroundf(v);
  if (r == 0) snprintf(out, size, "0°");
  else if (r < 0) snprintf(out, size, "−%d°", -r);
  else snprintf(out, size, sign ? "+%d°" : "%d°", r);
}

void formatTokens(long long n, char *out, int size) {
  if (n < 0) snprintf(out, size, "—");
  else if (n < 1000) snprintf(out, size, "%lld", n);
  else if (n < 1000000) snprintf(out, size, "%lld тыс.", (n + 500) / 1000);
  else if (n < 1000000000LL) {
    long long h = (n + 5000) / 10000;               // сотые доли миллиона
    snprintf(out, size, "%lld,%02lld млн", h / 100, h % 100);
  } else {
    long long h = (n + 50000000LL) / 100000000LL;   // десятые доли миллиарда
    snprintf(out, size, "%lld,%lld млрд", h / 10, h % 10);
  }
}

const char *weatherText(int c) {
  switch (c) {
    case 0: return "ясно";
    case 1: return "почти ясно";
    case 2: return "облачно";
    case 3: return "пасмурно";
    case 45: case 48: return "туман";
    case 51: case 53: case 55: return "морось";
    case 56: case 57: return "ледяная морось";
    case 61: return "слабый дождь";
    case 63: return "дождь";
    case 65: return "сильный дождь";
    case 66: case 67: return "ледяной дождь";
    case 71: return "слабый снег";
    case 73: return "снег";
    case 75: return "сильный снег";
    case 77: return "снежная крупа";
    case 80: return "ливни";
    case 81: return "ливень";
    case 82: return "сильный ливень";
    case 85: case 86: return "снегопад";
    case 95: return "гроза";
    case 96: case 99: return "гроза с градом";
    default: return "";
  }
}

// ------------------------------------------------------------------ иконки погоды
static void sun(TFT_eSPI &t, int x, int y, int r, uint16_t bg) {
  for (int i = 0; i < 8; i++) {
    float a = i * (float)M_PI / 4;
    t.drawWideLine(x + cosf(a) * (r + 4), y + sinf(a) * (r + 4), x + cosf(a) * (r + 8), y + sinf(a) * (r + 8),
                   2.5f, SUN, bg);
  }
  t.fillSmoothCircle(x, y, r, SUN, bg);
}

static void moon(TFT_eSPI &t, int x, int y, int r, uint16_t bg) {
  t.fillSmoothCircle(x, y, r, MOON, bg);
  t.fillSmoothCircle(x + r * 2 / 3, y - r / 3, r * 4 / 5, bg, MOON);
}

static void cloud(TFT_eSPI &t, int x, int y, int s, uint16_t col, uint16_t bg) {
  // s — половина ширины облака
  t.fillSmoothCircle(x - s / 2, y + s / 6, s / 2, col, bg);
  t.fillSmoothCircle(x + s / 6, y - s / 5, s * 3 / 5, col, bg);
  t.fillSmoothCircle(x + s * 3 / 5, y + s / 4, s * 2 / 5, col, bg);
  t.fillSmoothRoundRect(x - s, y + s / 6, 2 * s, s / 2 + 1, s / 4, col, bg);
}

static void weatherIcon(TFT_eSPI &t, int code, bool day, int x, int y, int s, uint16_t bg) {
  // s ≈ радиус иконки
  if (code == 0) { day ? sun(t, x, y, s * 2 / 3, bg) : moon(t, x, y, s * 3 / 4, bg); return; }
  if (code == 1 || code == 2) {
    if (day) sun(t, x - s / 3, y - s / 3, s / 2, bg); else moon(t, x - s / 3, y - s / 3, s / 2, bg);
    cloud(t, x + s / 6, y + s / 5, s * 3 / 4, CLOUD, bg);
    return;
  }
  if (code == 45 || code == 48) {
    for (int i = 0; i < 3; i++)
      t.drawWideLine(x - s + i * 4, y - s / 3 + i * s / 3, x + s - (2 - i) * 4, y - s / 3 + i * s / 3, 3, CLOUD, bg);
    return;
  }
  bool wet = (code >= 51 && code <= 67) || (code >= 80 && code <= 82);
  bool snow = (code >= 71 && code <= 77) || code == 85 || code == 86;
  bool storm = code >= 95;
  cloud(t, x, y - s / 4, s, (wet || snow || storm) ? CLOUD_DARK : CLOUD, bg);
  int by = y + s / 2;
  if (wet)
    for (int i = -1; i <= 1; i++) t.drawWideLine(x + i * s / 2, by, x + i * s / 2 - 3, by + s / 2, 2.5f, BLUE, bg);
  if (snow)
    for (int i = -1; i <= 1; i++) t.fillSmoothCircle(x + i * s / 2, by + s / 4 + (i & 1) * 3, 2, INK, bg);
  if (storm) {
    t.fillTriangle(x + 2, by - 2, x - 6, by + s / 3, x + 1, by + s / 3, WARN);
    t.fillTriangle(x - 1, by + s / 3 - 1, x + 6, by + s / 3 - 1, x - 4, by + s * 3 / 4, WARN);
  }
}

static void drop(TFT_eSPI &t, int x, int y, uint16_t bg) {
  t.fillTriangle(x, y - 6, x - 3, y, x + 3, y, BLUE);
  t.fillSmoothCircle(x, y + 1, 3, BLUE, bg);
}

// ------------------------------------------------------------------ экран 1: часы и погода сегодня
void screenClock(TFT_eSPI &t, const struct tm &now, const Weather &w, bool full) {
  static char lastDate[48];
  if (full) { t.fillScreen(BG); lastDate[0] = 0; }
  char buf[96];
  snprintf(buf, sizeof buf, "%02d:%02d", now.tm_hour, now.tm_min);
  useFont(t, F_TIME);
  t.setTextPadding(224);                           // у цифр нет хвостов: заливка фона стирает старые без мигания
  text(t, F_TIME, buf, 120, 64, MC_DATUM, INK, BG, true);
  t.setTextPadding(0);
  snprintf(buf, sizeof buf, "%s, %d %s", WDAY_FULL[now.tm_wday % 7], now.tm_mday, MONTH_GEN[now.tm_mon % 12]);
  textUpdate(t, F_TXT, buf, 120, 120, MC_DATUM, MUT, BG, 236, lastDate, sizeof lastDate);
  if (!full) return;

  t.drawFastHLine(24, 144, 192, TRACK);
  if (!w.valid) {
    text(t, F_TXT, "погода загружается…", 120, 190, MC_DATUM, DIM, BG);
    return;
  }
  weatherIcon(t, w.code, w.isDay, 54, 184, 26, BG);
  fmtTemp(w.temp, buf, sizeof buf);
  text(t, F_BIG, buf, 98, 176, ML_DATUM, INK, BG);
  text(t, F_SM, weatherText(w.code), 100, 202, ML_DATUM, MUT, BG);

  // нижняя строка: мин … макс, ветер, капля + вероятность осадков
  const WeatherDay &d = w.days[0];
  char lo[16], hi[16], pop[16] = "";
  if (d.valid) {
    fmtTemp(d.tmin, lo, sizeof lo);
    fmtTemp(d.tmax, hi, sizeof hi);
    snprintf(buf, sizeof buf, "%s … %s    ветер %.0f м/с    ", lo, hi, w.wind);
  } else {
    snprintf(buf, sizeof buf, "ветер %.0f м/с    ", w.wind);
  }
  if (d.valid && d.pop >= 0) snprintf(pop, sizeof pop, "%d%%", d.pop);
  int w1 = textW(t, F_SM, buf), w2 = pop[0] ? textW(t, F_SM, pop) + 10 : 0;
  int x0 = 120 - (w1 + w2) / 2;
  text(t, F_SM, buf, x0, 226, ML_DATUM, MUT, BG);
  if (pop[0]) {
    drop(t, x0 + w1 + 3, 226, BG);
    text(t, F_SM, pop, x0 + w1 + 10, 226, ML_DATUM, BLUE, BG);
  }
}

// ------------------------------------------------------------------ экран 2: прогноз на 3 дня
void screenForecast(TFT_eSPI &t, const Weather &w, const Settings &s, time_t now) {
  t.fillScreen(BG);
  text(t, F_SM, "ПОГОДА", 14, 14, TL_DATUM, BLUE, BG);
  text(t, F_SM, s.city, 226, 14, TR_DATUM, MUT, BG);
  if (!w.valid) {
    text(t, F_TXT, "нет данных о погоде", 120, 120, MC_DATUM, DIM, BG);
    return;
  }
  char buf[16];
  for (int i = 0; i < 3; i++) {
    const WeatherDay &d = w.days[i + 1];
    int x0 = 8 + i * 78, cx = x0 + 34;
    t.fillSmoothRoundRect(x0, 36, 68, 194, 12, CARD, BG);
    if (!d.valid) continue;
    text(t, F_MID, WDAY_SHORT[d.wday % 7], cx, 58, MC_DATUM, i == 0 ? ACC : INK, CARD);
    weatherIcon(t, d.code, true, cx, 104, 21, CARD);
    fmtTemp(d.tmax, buf, sizeof buf);
    text(t, F_MID, buf, cx, 152, MC_DATUM, INK, CARD);
    fmtTemp(d.tmin, buf, sizeof buf);
    text(t, F_TXT, buf, cx, 178, MC_DATUM, MUT, CARD);
    if (d.pop >= 0) {
      snprintf(buf, sizeof buf, "%d%%", d.pop);
      int tw = textW(t, F_SM, buf);
      drop(t, cx - tw / 2 - 5, 208, CARD);
      text(t, F_SM, buf, cx + 5, 208, MC_DATUM, BLUE, CARD);
    }
  }
  (void)now;
}

// ------------------------------------------------------------------ экран 3: лимиты Claude
static uint16_t levelColor(float pct, uint16_t normal) {
  if (pct >= 90) return RED;
  if (pct >= 75) return WARN;
  return normal;
}

static void ring(TFT_eSPI &t, int x, int y, int r, int ir, float pct, uint16_t col) {
  t.drawSmoothArc(x, y, r, ir, 0, 360, TRACK, BG, false);
  if (pct <= 0) return;
  if (pct >= 99.5f) { t.drawSmoothArc(x, y, r, ir, 0, 360, col, BG, false); return; }
  uint32_t end = (uint32_t)(180 + pct * 3.6f) % 360;   // 0° — низ, по часовой; старт сверху
  if (end == 180) end = 181;
  t.drawSmoothArc(x, y, r, ir, 180, end, col, TRACK, false);
}

static void resetText(time_t reset, time_t now, char *out, int size) {
  if (!reset) { out[0] = 0; return; }
  long left = (long)(reset - now);
  if (left <= 0) { snprintf(out, size, "сбрасывается"); return; }
  if (left < 3600) { snprintf(out, size, "сброс через %ld мин", (left + 59) / 60); return; }
  struct tm r;
  localtime_r(&reset, &r);
  if (left < 86400) snprintf(out, size, "сброс в %02d:%02d", r.tm_hour, r.tm_min);
  else snprintf(out, size, "сброс %s %02d:%02d", WDAY_SHORT[r.tm_wday % 7], r.tm_hour, r.tm_min);
}

static char lastFooter[64];

static void footerClaude(TFT_eSPI &t, const Claude &c, time_t now) {
  char buf[64];
  long age = c.updatedAt && now > c.updatedAt ? (long)(now - c.updatedAt) / 60 : 0;
  uint16_t col = DIM;
  if (c.error[0]) { snprintf(buf, sizeof buf, "%s", c.error); col = RED; }
  else if (age >= 20) { snprintf(buf, sizeof buf, "компьютер молчит %ld мин", age); col = WARN; }
  else if (age < 1) snprintf(buf, sizeof buf, "обновлено только что");
  else snprintf(buf, sizeof buf, "обновлено %ld мин назад", age);
  textUpdate(t, F_SM, buf, 120, 230, MC_DATUM, col, BG, 236, lastFooter, sizeof lastFooter);
}

void screenClaude(TFT_eSPI &t, const Claude &c, time_t now, bool full) {
  if (!c.valid) {
    screenMessage(t, "CLAUDE", "жду данные с компьютера", "запустите claude_clock.py", "на Windows (см. README)");
    return;
  }
  if (!full) { footerClaude(t, c, now); return; }
  t.fillScreen(BG);
  lastFooter[0] = 0;
  char buf[48];
  text(t, F_SM, "CLAUDE", 14, 12, TL_DATUM, ACC, BG);
  if (c.plan[0]) text(t, F_SM, c.plan, 226, 12, TR_DATUM, MUT, BG);

  // кольцо: текущая 5-часовая сессия
  float sp = c.session.pct;
  ring(t, 66, 92, 52, 42, sp < 0 ? 0 : sp, levelColor(sp, ACC));
  if (sp >= 0) snprintf(buf, sizeof buf, "%d%%", (int)lroundf(sp));
  else snprintf(buf, sizeof buf, "—");
  text(t, textW(t, F_NUM, buf) <= 2 * 42 - 14 ? F_NUM : F_MID, buf, 66, 86, MC_DATUM, INK, BG);
  text(t, F_SM, "сессия", 66, 110, MC_DATUM, MUT, BG);
  resetText(c.session.reset, now, buf, sizeof buf);
  text(t, F_SM, buf, 66, 160, MC_DATUM, MUT, BG);

  // полоски: неделя и лимиты по моделям
  static const uint16_t barCol[3] = {BLUE, GREEN, VIOLET};
  for (int i = 0; i < c.nbars && i < 3; i++) {
    const UsageBar &b = c.bars[i];
    int y = 40 + i * 40;
    text(t, F_SM, b.label, 132, y, TL_DATUM, MUT, BG);
    if (b.pct >= 0) snprintf(buf, sizeof buf, "%d%%", (int)lroundf(b.pct));
    else snprintf(buf, sizeof buf, "—");
    text(t, F_SM, buf, 226, y, TR_DATUM, INK, BG);
    t.fillSmoothRoundRect(132, y + 19, 94, 8, 4, TRACK, BG);
    if (b.pct > 0) {
      int w = (int)lroundf(94 * (b.pct > 100 ? 100 : b.pct) / 100);
      if (w < 8) w = 8;
      t.fillSmoothRoundRect(132, y + 19, w, 8, 4, levelColor(b.pct, barCol[i]), TRACK);
    }
  }

  t.drawFastHLine(14, 178, 212, TRACK);
  formatTokens(c.tokToday, buf, sizeof buf);
  text(t, F_SM, "токены сегодня", 14, 192, ML_DATUM, MUT, BG);
  text(t, F_MID, buf, 226, 191, MR_DATUM, INK, BG);
  formatTokens(c.tokSession, buf, sizeof buf);
  text(t, F_SM, "в этой сессии", 14, 212, ML_DATUM, MUT, BG);
  text(t, F_TXT, buf, 226, 212, MR_DATUM, INK, BG);
  footerClaude(t, c, now);
}

// ------------------------------------------------------------------ служебные сообщения
void screenMessage(TFT_eSPI &t, const char *title, const char *l1, const char *l2, const char *l3) {
  t.fillScreen(BG);
  text(t, F_MID, title, 120, 78, MC_DATUM, ACC, BG);
  text(t, F_TXT, l1, 120, 122, MC_DATUM, INK, BG);
  text(t, F_SM, l2, 120, 150, MC_DATUM, MUT, BG);
  text(t, F_SM, l3, 120, 170, MC_DATUM, MUT, BG);
}
