// Разбор JSON: погода Open-Meteo и данные Claude от компьютера. Собирается и в симуляторе.
#pragma once
#include <stddef.h>
#include "model.h"

// Адрес запроса к Open-Meteo (без ключа). https=false — обычный HTTP, ESP8266 так проще.
void weatherUrl(const Settings &s, bool https, char *out, size_t size);
bool parseWeather(const char *json, size_t len, Weather &w, time_t now);

// Тело POST /api/claude:
// {"plan":"Max","session":{"pct":42,"reset":1764500000},
//  "bars":[{"label":"неделя","pct":18,"reset":...},{"label":"Fable","pct":27}],
//  "tokens_today":1840000,"tokens_session":312000,"error":""}
bool parseClaude(const char *json, size_t len, Claude &c, time_t now, char *err, size_t errSize);
