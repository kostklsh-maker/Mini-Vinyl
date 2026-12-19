/*
 * Помню — «прогон» реальных дней через движок.
 * Данные: по строке на сутки, один символ на минуту (без координат).
 *   loc:  h дом · w работа · p место прогулок · s магазин · c, d другие частые места · t станция/остановка · o в пути
 *   wifi: 1 — виден домашний Wi-Fi
 *   mot:  s на месте · f пешком · v транспорт
 *   acc:  a ≤30 м · b ≤100 м · c хуже
 */
(function (root) {
  'use strict';
  const P = root.Pomnyu || (typeof require !== 'undefined' ? require('./engine.js') : null);
  const DAY = 1440;

  const join = (days, key) => days.map(d => d[key]).join('');

  // Смены: участки «работа» от 2 часов, разрывы меньше 90 минут склеиваются
  function shifts(days) {
    const loc = join(days, 'loc'), out = [];
    let i = 0;
    while (i < loc.length) {
      if (loc[i] !== 'w') { i++; continue; }
      let j = i; while (j < loc.length && loc[j] === 'w') j++;
      if (j - i >= 120) {
        const last = out[out.length - 1];
        if (last && i - last.end < 90) last.end = j; else out.push({ start: i, end: j });
      }
      i = j;
    }
    for (const s of out) {
      const h = (s.start % DAY) / 60;
      s.kind = h >= 19 || h < 3 ? 'night' : h >= 12 ? 'evening' : 'day';
    }
    return out;
  }

  const TYPES = {
    after_night: 'После ночной смены',
    night: 'Перед ночной сменой',
    day: 'Дневная смена',
    evening: 'Вечерняя смена',
    off: 'Выходной'
  };

  // Тип дня для минуты: в приложении он берётся из графика смен (календарь или выученный цикл)
  // Сутки после ночной смены делятся: утро (до 6 ч после смены) — «после ночной»,
  // а если вечером снова ночная, то после сна это уже «перед ночной сменой».
  function dayTypeAt(sh, m) {
    const ended = sh.filter(s => s.kind === 'night' && s.end <= m && m - s.end < 12 * 60);
    if (ended.some(s => m - s.end < 6 * 60)) return 'after_night';
    if (sh.some(s => s.kind === 'night' && s.start > m && s.start - m < 14 * 60)) return 'night';
    if (ended.length) return 'after_night';
    const dayStart = m - (m % DAY), dayEnd = dayStart + DAY;
    const today = sh.filter(s => s.start >= dayStart && s.start < dayEnd && s.end > m - 6 * 60);
    if (today.length) return today[0].kind;
    return 'off';
  }

  // Выходы из дома и возвращения
  function outings(days) {
    const loc = join(days, 'loc'), mot = join(days, 'mot'), res = [];
    let i = 0;
    while (i < loc.length && loc[i] !== 'h') i++;
    while (i < loc.length) {
      let j = i; while (j < loc.length && loc[j] === 'h') j++;
      let k = j; while (k < loc.length && loc[k] !== 'h') k++;
      if (j >= loc.length || k >= loc.length) break;
      const seg = loc.slice(j, k), mseg = mot.slice(j, k);
      res.push({
        start: j, end: k, dur: k - j,
        park: (seg.match(/p/g) || []).length,
        work: seg.includes('w'), transit: /t/.test(seg),
        walk: (mseg.match(/f/g) || []).length, veh: (mseg.match(/v/g) || []).length
      });
      i = k;
    }
    return res;
  }

  // Для оценки: возвращение — это когда человек пробыл дома от 5 минут.
  // Короткие «дома» на 1–3 минуты по пути (прошёл мимо подъезда, GPS прыгнул) склеиваются с прогулкой.
  function stays(days) {
    const raw = outings(days), res = [];
    for (const o of raw) {
      const last = res[res.length - 1];
      if (last && o.start - last.end < 5) {
        last.end = o.end; last.dur = last.end - last.start; last.work = last.work || o.work;
      } else res.push(Object.assign({}, o));
    }
    return res;
  }

  // Прогулка с собакой: 15–150 минут, без работы и станций, пешком или через место прогулок
  function walks(days, sh) {
    return outings(days)
      .filter(o => !o.work && !o.transit && o.dur >= 15 && o.dur <= 150 && o.veh <= 5 && (o.park >= 5 || o.walk >= 8))
      .map(o => Object.assign(o, { type: dayTypeAt(sh, o.start) }));
  }

  // Распорядок прогулок отдельно для каждого типа дня
  function learn(ws, nDays) {
    const slots = [];
    for (const type in TYPES) {
      const mins = ws.filter(w => w.type === type).map(w => ({ m: w.start % DAY, day: Math.floor(w.start / DAY) })).sort((a, b) => a.m - b.m);
      const groups = [];
      for (const x of mins) {
        const g = groups[groups.length - 1];
        if (g && x.m - g[g.length - 1].m < 120) g.push(x); else groups.push([x]);
      }
      for (const g of groups) {
        // слот — только если так было минимум в два разных дня
        if (new Set(g.map(x => x.day)).size < 2) continue;
        const v = g.map(x => x.m);
        const med = v[Math.floor(v.length / 2)];
        const q1 = v[Math.floor((v.length - 1) * 0.25)], q3 = v[Math.ceil((v.length - 1) * 0.75)];
        slots.push({ type, label: TYPES[type], median: med, spread: Math.max(10, Math.round((q3 - q1) / 2)), count: g.length, hm: P.hm(med) });
      }
    }
    return slots;
  }

  // Сон: дома, без движения, в окно сна для этого типа дня
  function sleepAt(days, sh, m) {
    const loc = join(days, 'loc'), mot = join(days, 'mot');
    if (loc[m] !== 'h') return false;
    for (let x = Math.max(0, m - 45); x <= m; x++) if (mot[x] !== 's') return false;
    const h = (m % DAY) / 60;
    const afterNight = sh.some(s => s.kind === 'night' && s.end <= m && m - s.end < 11 * 60);
    return afterNight ? h >= 9.5 && h < 18 : h >= 1 && h < 6.5;
  }

  /*
   * Проигрывает дни через Engine. Каждый раз, когда человек уходит из дома больше чем на 20 минут,
   * создаётся заметка «когда приду домой — собрать на прогулку». Плюс в начале суток — «перед прогулкой».
   * base — Date начала первых суток (полночь по местному времени).
   */
  function replay(days, base, opts) {
    opts = opts || {};
    const loc = join(days, 'loc'), wifi = join(days, 'wifi'), mot = join(days, 'mot'), acc = join(days, 'acc');
    const sh = shifts(days), ws = walks(days, sh), slots = learn(ws, days.length);
    const from = opts.from || 0, to = opts.to || loc.length;
    let t = base + from * 60000;
    const fired = [], log = [], tripNotes = [];
    const eng = new P.Engine({
      now: () => t,
      onNotify: ev => fired.push({ m: (t - base) / 60000, why: ev.why, titles: ev.notes.map(n => n.title), leaving: !!ev.leaving, kinds: ev.notes.map(n => n.trigger.type) }),
      onLog: l => log.push({ m: Math.round((l.t - base) / 60000), kind: l.kind, text: l.text }),
      dayType: now => dayTypeAt(sh, Math.floor((now - base) / 60000)),
      isQuiet: now => sleepAt(days, sh, Math.floor((now - base) / 60000))
    });
    eng.setRoutine(slots);
    const notes = []; let seq = 1;
    const add = (text, m) => { const n = Object.assign(P.parseNote(text, base + m * 60000), { id: seq++, status: 'active', created: base + m * 60000 }); notes.push(n); eng.setNotes(notes); return n; };
    const map = { h: 'home', w: 'work', p: 'park', s: 'shop' }, accM = { a: 20, b: 60, c: 150 }, motM = { s: 'still', f: 'walking', v: 'in_vehicle' };
    let pl, ss, mo, ac, awaySince = null, noteForTrip = false;
    for (let m = from; m < to; m++) {
      t = base + m * 60000;
      if (m % DAY === 0 || m === from) {
        // ежедневная заметка: вчерашняя, если не сработала, снимается (в приложении это повтор «каждый день»)
        notes.forEach(n => { if (n.daily && n.status === 'active') n.status = 'expired'; });
        add('Перед вечерней прогулкой дать собаке таблетку', m).daily = true;
      }
      const gp = map[loc[m]] || null, w = wifi[m] === '1' ? 'Home_5G' : null, mv = motM[mot[m]], a = accM[acc[m]];
      if (mv !== mo) { mo = mv; eng.signal({ type: 'motion', activity: mv }); }
      if (gp !== pl || (gp && a !== ac)) { pl = gp; ac = a; eng.signal({ type: 'gps', place: gp, accuracy: a }); }
      if (w !== ss) { ss = w; eng.signal({ type: 'wifi', ssid: w }); }
      // Ушёл из дома больше чем на 20 минут — пользователь надиктовал «когда приду домой…»
      if (loc[m] !== 'h') { if (awaySince === null) awaySince = m; if (!noteForTrip && m - awaySince >= 20 && !notes.some(n => n.trip && n.status === 'active')) { add('Когда приду домой, собрать на прогулку: поводок, пакеты, воду и ключи', m).trip = true; tripNotes.push(m); noteForTrip = true; } }
      else { awaySince = null; noteForTrip = false; }
      eng.tick();
    }
    // Оценка: для каждого возвращения, к которому была заметка «когда приду домой», —
    // через сколько минут после входа в дом пришло напоминание
    const arrivalBefore = m => { let a = Math.floor(m); while (a > 0 && loc[a] !== 'h') a--; while (a > 0 && loc[a - 1] === 'h') a--; return a; };
    const returns = stays(days).filter(o => o.start >= from && o.end < to).map(o => {
      const nm = tripNotes.find(x => x >= o.start && x < o.end);
      if (nm === undefined) return null;
      const f = fired.find(x => x.kinds.includes('arrive') && !x.leaving && x.m > nm && x.m <= o.end + 12 * 60);
      const at = f ? arrivalBefore(f.m) : null;
      return { left: o.start, back: o.end, fromWork: o.work, notifyAt: f ? f.m : null, arrival: at, delay: f ? f.m - at : null, late: !!f && f.m > o.end + 30 };
    }).filter(Boolean);
    const wrong = fired.filter(f => f.kinds.includes('arrive') && loc[Math.floor(f.m)] !== 'h');
    return { shifts: sh, walks: ws, slots, fired, log, returns, wrong, tripNotes, stays: stays(days) };
  }

  const api = { shifts, dayTypeAt, outings, stays, walks, learn, replay, TYPES };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.PomnyuReplay = api;
})(typeof self !== 'undefined' ? self : this);
