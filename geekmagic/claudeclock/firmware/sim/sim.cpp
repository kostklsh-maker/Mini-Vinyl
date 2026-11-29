// Симулятор: рисует экраны настоящим кодом из src/ и сохраняет картинки.
//   sh sim/build.sh   ->  sim/out/*.ppm (+ PNG, если есть Python с Pillow)
// Заодно проверяет, что частичная перерисовка раз в минуту даёт ту же картинку, что и полная.
#include <stdlib.h>
#include <sys/stat.h>
#include <string.h>
#include "../src/data.h"
#include "../src/screens.h"

static const char *WEATHER_JSON = R"({
 "latitude":32.08,"longitude":34.82,"timezone":"Asia/Jerusalem",
 "current":{"time":"2026-11-29T15:00","interval":900,"temperature_2m":21.6,"apparent_temperature":20.9,
   "relative_humidity_2m":58,"weather_code":2,"wind_speed_10m":3.4,"is_day":1},
 "daily":{"time":["2026-11-29","2026-11-30","2026-12-01","2026-12-02"],
   "weather_code":[2,61,0,95],"temperature_2m_max":[23.1,19.4,22.0,17.8],
   "temperature_2m_min":[14.2,13.1,12.6,-1.4],"precipitation_probability_max":[10,70,null,85]}})";

static const char *CLAUDE_JSON = R"({"plan":"Max 5x",
 "session":{"pct":42,"reset":%lld},
 "bars":[{"label":"неделя","pct":18},{"label":"Fable","pct":77},{"label":"Opus","pct":93}],
 "tokens_today":1843210,"tokens_session":312400,"error":""})";

static int failures = 0;

static void save(TFT_eSPI &t, const char *name) {
  char path[256];
  snprintf(path, sizeof path, "sim/out/%s.ppm", name);
  if (!t.savePPM(path)) { fprintf(stderr, "не записать %s\n", path); failures++; }
  else printf("  %s\n", path);
}

static void expectSame(const TFT_eSPI &a, const TFT_eSPI &b, const char *what) {
  int diff = 0;
  for (int i = 0; i < TFT_eSPI::W * TFT_eSPI::H; i++) diff += a.fb[i] != b.fb[i];
  if (diff) { printf("ОШИБКА: %s — отличается %d пикселей\n", what, diff); failures++; }
  else printf("  ок: %s\n", what);
}

int main() {
  setenv("TZ", "IST-2IDT,M3.4.4/26,M10.5.0", 1);
  tzset();
  struct tm tmv = {};
  tmv.tm_year = 126; tmv.tm_mon = 10; tmv.tm_mday = 29; tmv.tm_hour = 15; tmv.tm_min = 13; tmv.tm_isdst = -1;
  time_t now = mktime(&tmv);
  localtime_r(&now, &tmv);

  Settings s;
  Weather w;
  if (!parseWeather(WEATHER_JSON, strlen(WEATHER_JSON), w, now)) { puts("ОШИБКА: погода не разобралась"); return 1; }
  if (w.days[1].wday != 1 || w.days[2].pop != -1 || w.days[3].tmin > -1) { puts("ОШИБКА: дни недели/пропуски"); failures++; }

  char json[512], err[64];
  snprintf(json, sizeof json, CLAUDE_JSON, (long long)(now + 2 * 3600 + 27 * 60));
  Claude c;
  if (!parseClaude(json, strlen(json), c, now - 120, err, sizeof err)) { printf("ОШИБКА: %s\n", err); return 1; }
  if (c.nbars != 3 || c.tokToday != 1843210) { puts("ОШИБКА: данные Claude"); failures++; }
  Claude bad;
  if (parseClaude("{oops", 5, bad, now, err, sizeof err)) { puts("ОШИБКА: принят битый JSON"); failures++; }

  mkdir("sim/out", 0755);
  puts("экраны:");
  TFT_eSPI t;

  // Если помощник (companion) уже записал настоящий payload.json — нарисовать и его.
  if (FILE *pf = fopen("sim/out/payload.json", "rb")) {
    static char pj[4096];
    size_t n = fread(pj, 1, sizeof pj - 1, pf);
    fclose(pf);
    Claude fromPc;
    if (!parseClaude(pj, n, fromPc, now, err, sizeof err)) { printf("ОШИБКА: payload.json: %s\n", err); failures++; }
    else if (fromPc.nbars < 1 || fromPc.session.pct < 0) { puts("ОШИБКА: payload.json без лимитов"); failures++; }
    else { screenClaude(t, fromPc, now, true); save(t, "4_claude_from_companion"); }
  }
  screenClock(t, tmv, w, true);   save(t, "1_clock");
  screenForecast(t, w, s, now);   save(t, "2_forecast");
  screenClaude(t, c, now, true);  save(t, "3_claude");

  Claude stale = c;
  stale.updatedAt = now - 47 * 60;
  stale.session.pct = 100; stale.bars[0].pct = 0; stale.nbars = 1; stale.tokSession = -1;
  screenClaude(t, stale, now, true); save(t, "3b_claude_stale");
  Claude none;
  screenClaude(t, none, now, true); save(t, "3c_claude_nodata");
  Weather rainy = w;
  rainy.code = 65; rainy.temp = -3.2f; rainy.isDay = false;
  screenClock(t, tmv, rainy, true); save(t, "1b_clock_night_rain");
  screenMessage(t, "Настройка Wi-Fi", "подключитесь к сети", "ClaudeClock-setup", "и откройте 192.168.4.1");
  save(t, "0_setup");

  puts("частичная перерисовка:");
  struct tm a = tmv, b = tmv;
  a.tm_hour = 23; a.tm_min = 59; a.tm_wday = 0; a.tm_mday = 29;     // воскресенье 23:59
  b.tm_hour = 0;  b.tm_min = 0;  b.tm_wday = 1; b.tm_mday = 30;     // понедельник 00:00
  TFT_eSPI p, f;
  screenClock(p, a, w, true);
  screenClock(p, b, w, false);
  screenClock(f, b, w, true);
  expectSame(p, f, "смена минуты и даты на экране часов");
  Claude c2 = c;
  TFT_eSPI p2, f2;
  screenClaude(p2, c2, now, true);
  screenClaude(p2, c2, now + 25 * 60, false);
  screenClaude(f2, c2, now + 25 * 60, true);
  expectSame(p2, f2, "обновление подписи «обновлено N мин назад»");

  char buf[32];
  struct { long long n; const char *want; } cases[] = {
      {-1, "—"}, {950, "950"}, {312400, "312 тыс."}, {1843210, "1,84 млн"}, {2500000000LL, "2,5 млрд"}};
  for (auto &k : cases) {
    formatTokens(k.n, buf, sizeof buf);
    if (strcmp(buf, k.want)) { printf("ОШИБКА: formatTokens(%lld) = %s\n", k.n, buf); failures++; }
  }
  int missing = t.unknownGlyphs + p.unknownGlyphs + f.unknownGlyphs + p2.unknownGlyphs + f2.unknownGlyphs;
  if (missing) { printf("ОШИБКА: %d символов нет в шрифтах\n", missing); failures++; }
  printf(failures ? "\nПРОВАЛ: %d\n" : "\nвсё в порядке\n", failures);
  return failures ? 1 : 0;
}
