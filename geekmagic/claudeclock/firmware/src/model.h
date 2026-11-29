// Данные, которые показывают экраны. Без Arduino-зависимостей: собирается и в симуляторе.
#pragma once
#include <stdint.h>
#include <time.h>

struct WeatherDay {
  bool valid = false;
  int code = 0;          // код погоды WMO (Open-Meteo)
  float tmax = 0, tmin = 0;
  int pop = -1;          // вероятность осадков, %
  int wday = 0;          // 0 = воскресенье
};

struct Weather {
  bool valid = false;
  float temp = 0, feels = 0, wind = 0;
  int humidity = 0;
  int code = 0;
  bool isDay = true;
  WeatherDay days[4];    // [0] сегодня, [1..3] следующие дни
  time_t fetchedAt = 0;
};

struct UsageBar {
  char label[16] = "";
  float pct = -1;        // 0..100, -1 = нет данных
  time_t reset = 0;      // когда сбросится (unix), 0 = неизвестно
};

struct Claude {
  bool valid = false;
  char plan[16] = "";
  UsageBar session;      // 5-часовое окно
  UsageBar bars[3];      // неделя и лимиты по моделям
  int nbars = 0;
  long long tokToday = -1, tokSession = -1;
  time_t updatedAt = 0;  // когда компьютер прислал данные (по часам устройства)
  char error[64] = "";   // например «нужен вход в Claude Code»
};

struct Settings {
  char city[32] = "Рамат-Ган";
  float lat = 32.0823f, lon = 34.8107f;
  char tz[48] = "IST-2IDT,M3.4.4/26,M10.5.0";   // Израиль, с летним временем
  uint8_t screenOn[3] = {1, 1, 1};               // 0 часы+погода, 1 прогноз, 2 Claude
  uint16_t screenSec[3] = {20, 10, 15};
  uint8_t brightness = 80;                       // 0..100
  uint8_t nightBrightness = 15;
  uint8_t nightFrom = 23, nightTo = 7;           // часы ночного режима
  char token[33] = "";                           // пароль для /api/claude (необязательно)
};
