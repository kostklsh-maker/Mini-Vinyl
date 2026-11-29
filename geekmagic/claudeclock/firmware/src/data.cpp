#include "data.h"
#include <ArduinoJson.h>
#include <stdio.h>
#include <string.h>

void weatherUrl(const Settings &s, bool https, char *out, size_t size) {
  snprintf(out, size,
           "%s://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
           "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,is_day"
           "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
           "&timezone=auto&forecast_days=4&wind_speed_unit=ms",
           https ? "https" : "http", s.lat, s.lon);
}

// день недели по дате «ГГГГ-ММ-ДД» (0 = воскресенье), алгоритм Сакамото
static int weekday(const char *date) {
  int y, m, d;
  if (!date || sscanf(date, "%d-%d-%d", &y, &m, &d) != 3) return 0;
  static const int t[] = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
  if (m < 3) y -= 1;
  return (y + y / 4 - y / 100 + y / 400 + t[(m - 1) % 12] + d) % 7;
}

bool parseWeather(const char *json, size_t len, Weather &w, time_t now) {
  JsonDocument doc;
  if (deserializeJson(doc, json, len)) return false;
  JsonObject cur = doc["current"];
  JsonObject daily = doc["daily"];
  if (cur.isNull() || cur["temperature_2m"].isNull()) return false;
  Weather n;
  n.temp = cur["temperature_2m"] | 0.0f;
  n.feels = cur["apparent_temperature"] | n.temp;
  n.humidity = cur["relative_humidity_2m"] | 0;
  n.code = cur["weather_code"] | 0;
  n.wind = cur["wind_speed_10m"] | 0.0f;
  n.isDay = (cur["is_day"] | 1) != 0;
  JsonArray times = daily["time"];
  for (int i = 0; i < 4 && i < (int)times.size(); i++) {
    WeatherDay &d = n.days[i];
    if (daily["temperature_2m_max"][i].isNull()) continue;
    d.valid = true;
    d.code = daily["weather_code"][i] | 0;
    d.tmax = daily["temperature_2m_max"][i] | 0.0f;
    d.tmin = daily["temperature_2m_min"][i] | 0.0f;
    d.pop = daily["precipitation_probability_max"][i].isNull() ? -1 : (int)(daily["precipitation_probability_max"][i] | 0);
    d.wday = weekday(times[i].as<const char *>());
  }
  n.valid = true;
  n.fetchedAt = now;
  w = n;
  return true;
}

static void readBar(JsonVariantConst v, UsageBar &b) {
  snprintf(b.label, sizeof b.label, "%s", (const char *)(v["label"] | ""));
  b.pct = v["pct"].isNull() ? -1.0f : (float)(v["pct"] | 0.0);
  b.reset = (time_t)(v["reset"] | (long long)0);
}

bool parseClaude(const char *json, size_t len, Claude &c, time_t now, char *err, size_t errSize) {
  JsonDocument doc;
  DeserializationError e = deserializeJson(doc, json, len);
  if (e) { snprintf(err, errSize, "JSON: %s", e.c_str()); return false; }
  if (!doc.is<JsonObject>()) { snprintf(err, errSize, "ожидался объект JSON"); return false; }
  Claude n;
  snprintf(n.plan, sizeof n.plan, "%s", (const char *)(doc["plan"] | ""));
  snprintf(n.error, sizeof n.error, "%s", (const char *)(doc["error"] | ""));
  readBar(doc["session"], n.session);
  JsonArray bars = doc["bars"];
  for (JsonVariant b : bars) {
    if (n.nbars >= 3) break;
    readBar(b, n.bars[n.nbars++]);
  }
  n.tokToday = doc["tokens_today"].isNull() ? -1 : (long long)(doc["tokens_today"] | 0LL);
  n.tokSession = doc["tokens_session"].isNull() ? -1 : (long long)(doc["tokens_session"] | 0LL);
  n.updatedAt = now;
  n.valid = true;
  c = n;
  return true;
}
