// Три экрана и служебные сообщения. Код рисования общий для часов и симулятора (sim/).
#pragma once
#include <TFT_eSPI.h>
#include "model.h"

enum ScreenId { SCREEN_CLOCK = 0, SCREEN_FORECAST = 1, SCREEN_CLAUDE = 2, SCREEN_COUNT = 3 };

// full = перерисовать всё; иначе только то, что меняется раз в минуту
void screenClock(TFT_eSPI &t, const struct tm &now, const Weather &w, bool full);
void screenForecast(TFT_eSPI &t, const Weather &w, const Settings &s, time_t now);
void screenClaude(TFT_eSPI &t, const Claude &c, time_t now, bool full);
void screenMessage(TFT_eSPI &t, const char *title, const char *l1, const char *l2 = "", const char *l3 = "");

const char *weatherText(int code);
void formatTokens(long long n, char *out, int size);
