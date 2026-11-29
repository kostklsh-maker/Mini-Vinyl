// Симулятор экрана: та часть API TFT_eSPI, которой пользуется screens.cpp.
// Рисует в память 240×240 (RGB565) и сохраняет картинку. Шрифты .vlw разбираются
// и ставятся на место по тем же правилам, что в TFT_eSPI/Extensions/Smooth_font.cpp;
// сглаженный текст смешивается с заявленным цветом фона, как на настоящих часах.
#pragma once
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <vector>

#define TL_DATUM 0
#define TC_DATUM 1
#define TR_DATUM 2
#define ML_DATUM 3
#define MC_DATUM 4
#define MR_DATUM 5
#define BL_DATUM 6
#define BC_DATUM 7
#define BR_DATUM 8

class TFT_eSPI {
 public:
  static const int W = 240, H = 240;
  uint16_t fb[W * H];
  int unknownGlyphs = 0;

  TFT_eSPI() { fillScreen(0); }
  int width() const { return W; }
  int height() const { return H; }

  // ---- цвет
  static uint16_t color565(uint8_t r, uint8_t g, uint8_t b) { return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3); }
  static uint16_t alphaBlend(uint8_t a, uint16_t fg, uint16_t bg) {
    int fr = (fg >> 11) & 31, fg_ = (fg >> 5) & 63, fb_ = fg & 31;
    int br = (bg >> 11) & 31, bg_ = (bg >> 5) & 63, bb = bg & 31;
    int r = (fr * a + br * (255 - a)) / 255, g = (fg_ * a + bg_ * (255 - a)) / 255, b = (fb_ * a + bb * (255 - a)) / 255;
    return (r << 11) | (g << 5) | b;
  }

  // ---- примитивы
  void drawPixel(int x, int y, uint16_t c) { if (x >= 0 && y >= 0 && x < W && y < H) fb[y * W + x] = c; }
  void fillScreen(uint16_t c) { for (int i = 0; i < W * H; i++) fb[i] = c; }
  void fillRect(int x, int y, int w, int h, uint16_t c) {
    for (int j = y; j < y + h; j++) for (int i = x; i < x + w; i++) drawPixel(i, j, c);
  }
  void drawFastHLine(int x, int y, int w, uint16_t c) { fillRect(x, y, w, 1, c); }
  void drawFastVLine(int x, int y, int h, uint16_t c) { fillRect(x, y, 1, h, c); }

  // Сглаживание по покрытию пикселя (суперсэмплинг 4×4); bg — заявленный фон, как в TFT_eSPI
  template <class F> void aa(int x0, int y0, int x1, int y1, uint16_t fg, uint32_t bg, F inside) {
    for (int y = y0; y <= y1; y++)
      for (int x = x0; x <= x1; x++) {
        int n = 0;
        for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++)
          n += inside(x + (sx + 0.5f) / 4, y + (sy + 0.5f) / 4) ? 1 : 0;
        if (!n || x < 0 || y < 0 || x >= W || y >= H) continue;
        uint16_t back = bg > 0xFFFF ? fb[y * W + x] : (uint16_t)bg;
        fb[y * W + x] = n == 16 ? fg : alphaBlend(n * 255 / 16, fg, back);
      }
  }
  void fillSmoothCircle(int x, int y, int r, uint16_t c, uint32_t bg = 0x00FFFFFF) {
    float cx = x + 0.5f, cy = y + 0.5f, rr = r + 0.5f;
    aa(x - r - 1, y - r - 1, x + r + 1, y + r + 1, c, bg,
       [&](float px, float py) { return (px - cx) * (px - cx) + (py - cy) * (py - cy) <= rr * rr; });
  }
  void fillCircle(int x, int y, int r, uint16_t c) { fillSmoothCircle(x, y, r, c, 0x00FFFFFF); }
  void drawSpot(float ax, float ay, float r, uint16_t c, uint32_t bg = 0x00FFFFFF) {
    aa((int)(ax - r - 1), (int)(ay - r - 1), (int)(ax + r + 1), (int)(ay + r + 1), c, bg,
       [&](float px, float py) { return (px - ax - 0.5f) * (px - ax - 0.5f) + (py - ay - 0.5f) * (py - ay - 0.5f) <= r * r; });
  }
  void fillSmoothRoundRect(int x, int y, int w, int h, int r, uint16_t c, uint32_t bg = 0x00FFFFFF) {
    if (r > w / 2) r = w / 2;
    if (r > h / 2) r = h / 2;
    aa(x, y, x + w - 1, y + h - 1, c, bg, [&](float px, float py) {
      float qx = fabsf(px - (x + w / 2.0f)) - (w / 2.0f - r), qy = fabsf(py - (y + h / 2.0f)) - (h / 2.0f - r);
      float ox = qx > 0 ? qx : 0, oy = qy > 0 ? qy : 0;
      return sqrtf(ox * ox + oy * oy) + fminf(fmaxf(qx, qy), 0.f) <= r;
    });
  }
  void fillRoundRect(int x, int y, int w, int h, int r, uint16_t c) { fillSmoothRoundRect(x, y, w, h, r, c, c); }
  void drawWideLine(float ax, float ay, float bx, float by, float wd, uint16_t c, uint32_t bg = 0x00FFFFFF) {
    float r = wd / 2;
    aa((int)(fminf(ax, bx) - r - 1), (int)(fminf(ay, by) - r - 1), (int)(fmaxf(ax, bx) + r + 1),
       (int)(fmaxf(ay, by) + r + 1), c, bg, [&](float px, float py) {
         px -= 0.5f; py -= 0.5f;
         float dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
         float tt = l2 > 0 ? ((px - ax) * dx + (py - ay) * dy) / l2 : 0;
         tt = fminf(1, fmaxf(0, tt));
         float ex = px - (ax + tt * dx), ey = py - (ay + tt * dy);
         return ex * ex + ey * ey <= r * r;
       });
  }
  void fillTriangle(int x0, int y0, int x1, int y1, int x2, int y2, uint16_t c) {
    auto edge = [](float ax, float ay, float bx, float by, float px, float py) {
      return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    };
    int minx = fminf(x0, fminf(x1, x2)), maxx = fmaxf(x0, fmaxf(x1, x2));
    int miny = fminf(y0, fminf(y1, y2)), maxy = fmaxf(y0, fmaxf(y1, y2));
    for (int y = miny; y <= maxy; y++)
      for (int x = minx; x <= maxx; x++) {
        float px = x + 0.5f, py = y + 0.5f;
        float a = edge(x0, y0, x1, y1, px, py), b = edge(x1, y1, x2, y2, px, py), d = edge(x2, y2, x0, y0, px, py);
        if ((a >= 0 && b >= 0 && d >= 0) || (a <= 0 && b <= 0 && d <= 0)) drawPixel(x, y, c);
      }
  }
  // Углы как в TFT_eSPI: 0° внизу (6 часов), по часовой стрелке; end < start — через 0°
  void drawSmoothArc(int x, int y, int r, int ir, uint32_t start, uint32_t end, uint16_t c, uint32_t bg, bool roundEnds = false) {
    if (start > 360) start = 360;
    if (end > 360) end = 360;
    if (start == end) return;
    bool full = start == 0 && end == 360;
    float cx = x + 0.5f, cy = y + 0.5f;
    auto inAngle = [&](float px, float py) {
      if (full) return true;
      float a = atan2f(-(px - cx), (py - cy)) * 180 / (float)M_PI;   // x = -sin a, y = cos a
      if (a < 0) a += 360;
      return start < end ? (a >= start && a <= end) : (a >= start || a <= end);
    };
    aa(x - r - 1, y - r - 1, x + r + 1, y + r + 1, c, bg, [&](float px, float py) {
      float d2 = (px - cx) * (px - cx) + (py - cy) * (py - cy);
      return d2 <= (r + 0.5f) * (r + 0.5f) && d2 >= (ir - 0.5f) * (ir - 0.5f) && inAngle(px, py);
    });
    if (roundEnds && !full) {
      float rad = (r - ir) / 2.0f, mid = (r + ir) / 2.0f;
      for (uint32_t a : {start, end}) {
        float ar = a * (float)M_PI / 180;
        drawSpot(x - sinf(ar) * mid, y + cosf(ar) * mid, rad, c, bg);
      }
    }
  }

  // ---- сглаженные шрифты (.vlw из PROGMEM)
  struct Glyph { uint16_t code; uint8_t h, w, adv; int16_t dy; int8_t dx; uint32_t off; };
  std::vector<Glyph> glyphs;
  const uint8_t *fontData = nullptr;
  int ascent = 0, descent = 0, yAdvance = 0, spaceWidth = 0;
  uint8_t datum = TL_DATUM;
  uint16_t textcolor = 0xFFFF, textbgcolor = 0;
  bool fillbg = false;
  int padding = 0;

  static uint32_t rd32(const uint8_t *p) { return (uint32_t)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }
  void loadFont(const uint8_t *a) {
    fontData = a;
    glyphs.clear();
    uint32_t n = rd32(a);
    ascent = rd32(a + 16);
    descent = rd32(a + 20);
    yAdvance = ascent + descent;
    spaceWidth = yAdvance / 4;
    uint32_t off = 24 + n * 28;
    for (uint32_t i = 0; i < n; i++) {
      const uint8_t *g = a + 24 + i * 28;
      Glyph gl{(uint16_t)rd32(g), (uint8_t)rd32(g + 4), (uint8_t)rd32(g + 8), (uint8_t)rd32(g + 12),
               (int16_t)rd32(g + 16), (int8_t)rd32(g + 20), off};
      off += gl.w * gl.h;
      glyphs.push_back(gl);
    }
  }
  void unloadFont() { fontData = nullptr; glyphs.clear(); }
  int fontHeight() const { return yAdvance; }
  void setTextDatum(uint8_t d) { datum = d; }
  void setTextColor(uint16_t fg, uint16_t bg, bool fill = false) { textcolor = fg; textbgcolor = bg; fillbg = fill; }
  void setTextColor(uint16_t fg) { textcolor = fg; }
  void setTextPadding(int p) { padding = p; }

  static std::vector<uint16_t> utf8(const char *s) {
    std::vector<uint16_t> out;
    const uint8_t *p = (const uint8_t *)s;
    while (*p) {
      uint16_t c = *p++;
      if ((c & 0xE0) == 0xC0 && *p) c = ((c & 0x1F) << 6) | (*p++ & 0x3F);
      else if ((c & 0xF0) == 0xE0 && p[0] && p[1]) { c = ((c & 0x0F) << 12) | ((p[0] & 0x3F) << 6) | (p[1] & 0x3F); p += 2; }
      out.push_back(c);
    }
    return out;
  }
  const Glyph *find(uint16_t c) const {
    for (auto &g : glyphs) if (g.code == c) return &g;
    return nullptr;
  }
  int textWidth(const char *s) {
    auto cs = utf8(s);
    int w = 0;
    for (size_t i = 0; i < cs.size(); i++) {
      if (cs[i] == 0x20) { w += spaceWidth; continue; }
      const Glyph *g = find(cs[i]);
      if (!g) { w += spaceWidth + 1; continue; }
      if (w == 0 && g->dx < 0) w -= g->dx;
      w += (i + 1 < cs.size()) ? g->adv : g->dx + g->w;
    }
    return w;
  }
  int drawString(const char *s, int x, int y) {
    int cw = textWidth(s), ch = yAdvance;
    switch (datum) {
      case TC_DATUM: x -= cw / 2; break;
      case TR_DATUM: x -= cw; break;
      case ML_DATUM: y -= ch / 2; break;
      case MC_DATUM: x -= cw / 2; y -= ch / 2; break;
      case MR_DATUM: x -= cw; y -= ch / 2; break;
      case BL_DATUM: y -= ch; break;
      case BC_DATUM: x -= cw / 2; y -= ch; break;
      case BR_DATUM: x -= cw; y -= ch; break;
    }
    if (fillbg && padding > cw) {   // как setTextPadding: стереть поле шириной padding
      int px = datum % 3 == 1 ? x - (padding - cw) / 2 : datum % 3 == 2 ? x - (padding - cw) : x;
      fillRect(px, y, padding, ch, textbgcolor);
    } else if (fillbg) {
      fillRect(x, y, cw, ch, textbgcolor);
    }
    int cx = x;
    for (uint16_t c : utf8(s)) {
      if (c == 0x20) { cx += spaceWidth; continue; }
      const Glyph *g = find(c);
      if (!g) { unknownGlyphs++; fprintf(stderr, "нет глифа U+%04X\n", c); cx += spaceWidth + 1; continue; }
      if (cx == x && g->dx < 0) cx -= g->dx;
      int gy = y + ascent - g->dy, gx = cx + g->dx;
      for (int j = 0; j < g->h; j++)
        for (int i = 0; i < g->w; i++) {
          uint8_t a = fontData[g->off + i + g->w * j];
          if (a) drawPixel(gx + i, gy + j, a == 255 ? textcolor : alphaBlend(a, textcolor, textbgcolor));
        }
      cx += g->adv;
    }
    return cw;
  }

  // ---- сохранить PPM (в PNG переводит sim/render.py)
  bool savePPM(const char *path) const {
    FILE *f = fopen(path, "wb");
    if (!f) return false;
    fprintf(f, "P6\n%d %d\n255\n", W, H);
    for (int i = 0; i < W * H; i++) {
      uint16_t c = fb[i];
      uint8_t rgb[3] = {(uint8_t)(((c >> 11) & 31) * 255 / 31), (uint8_t)(((c >> 5) & 63) * 255 / 63), (uint8_t)((c & 31) * 255 / 31)};
      fwrite(rgb, 1, 3, f);
    }
    fclose(f);
    return true;
  }
};
