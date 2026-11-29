// ClaudeClock — прошивка для GeekMagic SmallTV Ultra.
// Экраны: часы + погода сегодня, прогноз на 3 дня, лимиты Claude (данные шлёт компьютер).
// Погоду часы берут сами (Open-Meteo, без ключа), время — по NTP.
//
// Порядок include важен: веб-сервер раньше TFT_eSPI (иначе конфликт имён FS).
#include <Arduino.h>
#include <ESP8266WiFi.h>
#include <ESP8266WebServer.h>
#include <ESP8266HTTPUpdateServer.h>
#include <ESP8266mDNS.h>
#include <ESP8266HTTPClient.h>
#include <WiFiClientSecureBearSSL.h>
#include <LittleFS.h>
#include <WiFiManager.h>
#include <ArduinoJson.h>
#include <time.h>

#include "data.h"
#include "screens.h"
#include "webpage.h"

#ifndef CLOCK_VERSION
#define CLOCK_VERSION "dev"
#endif

static const int PIN_BACKLIGHT = 5;   // ШИМ инвертирован: 0 = максимум
static const int PIN_BUTTON = 4;      // сенсорная кнопка, LOW при касании
static const char *HOSTNAME = "claudeclock";
static const char *SETTINGS_FILE = "/settings.json";
static const uint32_t WEATHER_EVERY_MS = 15UL * 60 * 1000;
static const uint32_t WEATHER_RETRY_MS = 60UL * 1000;
static const uint32_t PAUSE_AFTER_TAP_MS = 60UL * 1000;

TFT_eSPI tft;
ESP8266WebServer server(80);
ESP8266HTTPUpdateServer updater;

Settings settings;
Weather weather;
Claude claude;

int screen = SCREEN_CLOCK;
uint32_t screenSince = 0, pausedUntil = 0, nextWeatherAt = 0;
int lastMinute = -1;
bool needFull = true;
bool timeOk = false;
int appliedBrightness = -1;

// ------------------------------------------------------------------ настройки
void loadSettings() {
  File f = LittleFS.open(SETTINGS_FILE, "r");
  if (!f) return;
  JsonDocument d;
  if (deserializeJson(d, f)) { f.close(); return; }
  f.close();
  Settings s;
  snprintf(s.city, sizeof s.city, "%s", (const char *)(d["city"] | s.city));
  s.lat = d["lat"] | s.lat;
  s.lon = d["lon"] | s.lon;
  snprintf(s.tz, sizeof s.tz, "%s", (const char *)(d["tz"] | s.tz));
  for (int i = 0; i < 3; i++) {
    s.screenOn[i] = d["on"][i] | s.screenOn[i];
    s.screenSec[i] = d["sec"][i] | s.screenSec[i];
  }
  s.brightness = d["br"] | s.brightness;
  s.nightBrightness = d["nbr"] | s.nightBrightness;
  s.nightFrom = d["nf"] | s.nightFrom;
  s.nightTo = d["nt"] | s.nightTo;
  snprintf(s.token, sizeof s.token, "%s", (const char *)(d["token"] | ""));
  settings = s;
}

void settingsJson(JsonDocument &d) {
  d["city"] = settings.city;
  d["lat"] = settings.lat;
  d["lon"] = settings.lon;
  d["tz"] = settings.tz;
  for (int i = 0; i < 3; i++) { d["on"][i] = settings.screenOn[i]; d["sec"][i] = settings.screenSec[i]; }
  d["br"] = settings.brightness;
  d["nbr"] = settings.nightBrightness;
  d["nf"] = settings.nightFrom;
  d["nt"] = settings.nightTo;
  d["token"] = settings.token;
}

bool saveSettings() {
  JsonDocument d;
  settingsJson(d);
  File f = LittleFS.open(SETTINGS_FILE, "w");
  if (!f) return false;
  serializeJson(d, f);
  f.close();
  return true;
}

// ------------------------------------------------------------------ подсветка
void setBacklight(int pct) {
  pct = constrain(pct, 0, 100);
  if (pct == appliedBrightness) return;
  analogWrite(PIN_BACKLIGHT, map(pct, 0, 100, 1023, 0));
  appliedBrightness = pct;
}

void updateBrightness(const struct tm *now) {
  int b = settings.brightness;
  if (now) {
    int h = now->tm_hour, f = settings.nightFrom, t = settings.nightTo;
    bool night = f == t ? false : (f < t ? (h >= f && h < t) : (h >= f || h < t));
    if (night) b = settings.nightBrightness;
  }
  setBacklight(b);
}

// ------------------------------------------------------------------ погода
bool fetchWeather() {
  char url[400];
  for (int attempt = 0; attempt < 2; attempt++) {     // сначала HTTP, потом HTTPS
    bool https = attempt == 1;
    weatherUrl(settings, https, url, sizeof url);
    HTTPClient http;
    WiFiClient plain;
    BearSSL::WiFiClientSecure secure;
    bool ok;
    if (https) {
      secure.setInsecure();                          // часы не хранят корневые сертификаты
      secure.setBufferSizes(4096, 512);
      ok = http.begin(secure, url);
    } else {
      ok = http.begin(plain, url);
    }
    if (!ok) continue;
    http.setTimeout(8000);
    int code = http.GET();
    if (code == 200) {
      String body = http.getString();
      http.end();
      if (parseWeather(body.c_str(), body.length(), weather, time(nullptr))) {
        Serial.printf("погода: %.1f°, код %d (%s)\n", weather.temp, weather.code, https ? "https" : "http");
        return true;
      }
      Serial.println("погода: не разобрал ответ");
    } else {
      Serial.printf("погода: HTTP %d (%s)\n", code, https ? "https" : "http");
      http.end();
    }
  }
  return false;
}

// ------------------------------------------------------------------ экраны
bool enabled(int s) { return settings.screenOn[s]; }

int nextScreen(int from) {
  for (int i = 1; i <= SCREEN_COUNT; i++) {
    int s = (from + i) % SCREEN_COUNT;
    if (enabled(s)) return s;
  }
  return SCREEN_CLOCK;
}

void showScreen(int s) {
  screen = s;
  screenSince = millis();
  needFull = true;
}

void draw() {
  time_t now = time(nullptr);
  struct tm lt;
  localtime_r(&now, &lt);
  if (!timeOk && screen != SCREEN_CLAUDE) {
    if (needFull) screenMessage(tft, "ClaudeClock", "синхронизирую время…", WiFi.localIP().toString().c_str(), "");
    needFull = false;
    return;
  }
  bool full = needFull;
  needFull = false;
  if (!full && lt.tm_min == lastMinute) return;
  lastMinute = lt.tm_min;
  updateBrightness(timeOk ? &lt : nullptr);
  switch (screen) {
    case SCREEN_CLOCK: screenClock(tft, lt, weather, full); break;
    case SCREEN_FORECAST: if (full) screenForecast(tft, weather, settings, now); break;
    case SCREEN_CLAUDE: screenClaude(tft, claude, now, full); break;
  }
}

// ------------------------------------------------------------------ кнопка
void handleButton() {
  static bool down = false;
  static uint32_t since = 0;
  bool pressed = digitalRead(PIN_BUTTON) == LOW;
  if (pressed && !down) { down = true; since = millis(); }
  if (!pressed && down) {
    down = false;
    uint32_t held = millis() - since;
    if (held < 40) return;                              // дребезг
    if (held >= 2000) {                                 // долгое касание: адрес часов
      screenMessage(tft, "ClaudeClock", WiFi.localIP().toString().c_str(), "http://claudeclock.local", CLOCK_VERSION);
      pausedUntil = millis() + 8000;
      screenSince = millis();
      needFull = false;
      return;
    }
    showScreen(nextScreen(screen));
    pausedUntil = millis() + PAUSE_AFTER_TAP_MS;
  }
}

// ------------------------------------------------------------------ веб
bool authorized() {
  if (!settings.token[0]) return true;
  String t = server.hasHeader("X-Token") ? server.header("X-Token") : server.arg("token");
  return t == settings.token;
}

void sendJson(int code, JsonDocument &d) {
  String out;
  serializeJson(d, out);
  server.send(code, "application/json; charset=utf-8", out);
}

void setupWeb() {
  server.collectHeaders("X-Token");

  server.on("/", HTTP_GET, [] { server.send_P(200, "text/html; charset=utf-8", PAGE_HTML); });

  server.on("/api/info", HTTP_GET, [] {
    JsonDocument d;
    d["m"] = "ClaudeClock";
    d["v"] = CLOCK_VERSION;
    d["ip"] = WiFi.localIP().toString();
    d["screen"] = screen;
    d["heap"] = ESP.getFreeHeap();
    d["time_ok"] = timeOk;
    d["weather"] = weather.valid;
    d["claude_age"] = claude.valid ? (long)(time(nullptr) - claude.updatedAt) / 60 : -1;
    sendJson(200, d);
  });

  server.on("/api/settings", HTTP_GET, [] {
    JsonDocument d;
    settingsJson(d);
    sendJson(200, d);
  });

  server.on("/api/settings", HTTP_POST, [] {
    JsonDocument d;
    if (deserializeJson(d, server.arg("plain"))) { server.send(400, "text/plain", "bad json"); return; }
    bool tzChanged = strcmp(settings.tz, d["tz"] | settings.tz) != 0;
    bool placeChanged = fabsf(settings.lat - (float)(d["lat"] | settings.lat)) > 0.0001f ||
                        fabsf(settings.lon - (float)(d["lon"] | settings.lon)) > 0.0001f;
    File f = LittleFS.open(SETTINGS_FILE, "w");
    if (f) { serializeJson(d, f); f.close(); }
    loadSettings();
    if (tzChanged) { setenv("TZ", settings.tz, 1); tzset(); }
    if (placeChanged) nextWeatherAt = millis();
    appliedBrightness = -1;
    if (!enabled(screen)) showScreen(nextScreen(screen));
    needFull = true;
    server.send(200, "text/plain", "ok");
  });

  server.on("/api/claude", HTTP_POST, [] {
    if (!authorized()) { server.send(401, "text/plain", "token"); return; }
    char err[64];
    const String &body = server.arg("plain");
    if (!parseClaude(body.c_str(), body.length(), claude, time(nullptr), err, sizeof err)) {
      server.send(400, "text/plain", err);
      return;
    }
    if (screen == SCREEN_CLAUDE) needFull = true;
    server.send(200, "application/json", "{\"ok\":true}");
  });

  server.on("/api/screen", HTTP_GET, [] {
    int n = server.arg("n").toInt();
    if (n < 0 || n >= SCREEN_COUNT) { server.send(400, "text/plain", "n=0..2"); return; }
    showScreen(n);
    pausedUntil = millis() + PAUSE_AFTER_TAP_MS;
    server.send(200, "text/plain", "ok");
  });

  server.on("/api/brightness", HTTP_GET, [] {
    settings.brightness = constrain(server.arg("v").toInt(), 0, 100);
    saveSettings();
    appliedBrightness = -1;
    needFull = true;
    server.send(200, "text/plain", "ok");
  });

  server.onNotFound([] { server.send(404, "text/plain", "not found"); });
  updater.setup(&server, "/update");        // прошивка по Wi-Fi: страница /update
  server.begin();
  MDNS.begin(HOSTNAME);
  MDNS.addService("http", "tcp", 80);
}

// ------------------------------------------------------------------ старт
void setup() {
  Serial.begin(115200);
  Serial.printf("\nClaudeClock %s\n", CLOCK_VERSION);
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  pinMode(PIN_BACKLIGHT, OUTPUT);
  analogWriteFreq(1000);
  analogWriteRange(1023);
  setBacklight(settings.brightness);

  tft.init();
  tft.setRotation(0);
  tft.invertDisplay(true);
  screenMessage(tft, "ClaudeClock", "подключаюсь к Wi-Fi…", CLOCK_VERSION, "");

  LittleFS.begin();
  loadSettings();
  setBacklight(settings.brightness);

  WiFi.hostname(HOSTNAME);
  WiFiManager wm;
  wm.setAPCallback([](WiFiManager *) {
    screenMessage(tft, "Настройка Wi-Fi", "подключитесь к сети", "ClaudeClock-setup", "и откройте 192.168.4.1");
  });
  wm.setConnectTimeout(30);
  if (!wm.autoConnect("ClaudeClock-setup")) ESP.restart();

  setenv("TZ", settings.tz, 1);
  tzset();
  configTime(settings.tz, "pool.ntp.org", "time.google.com", "time.cloudflare.com");
  setupWeb();
  screenMessage(tft, "ClaudeClock", WiFi.localIP().toString().c_str(), "http://claudeclock.local", "");
  delay(1500);
  showScreen(enabled(SCREEN_CLOCK) ? SCREEN_CLOCK : nextScreen(SCREEN_CLOCK));
}

void loop() {
  server.handleClient();
  MDNS.update();
  handleButton();

  if (!timeOk && time(nullptr) > 1700000000) { timeOk = true; needFull = true; }

  if (timeOk && (int32_t)(millis() - nextWeatherAt) >= 0) {
    nextWeatherAt = millis() + (fetchWeather() ? WEATHER_EVERY_MS : WEATHER_RETRY_MS);
    if (screen != SCREEN_CLAUDE) needFull = true;
  }

  uint32_t ms = millis();
  if ((int32_t)(ms - pausedUntil) >= 0 && ms - screenSince >= settings.screenSec[screen] * 1000UL) {
    int n = nextScreen(screen);
    if (n != screen) showScreen(n);
    else screenSince = ms;
  }
  draw();
  delay(10);
}
