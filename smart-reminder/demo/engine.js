/*
 * Помню — ядро умной напоминалки.
 * 1) parseNote(text, now)  — разбирает фразу на русском: что сделать / что взять и КОГДА напомнить.
 * 2) Engine                — сводит сигналы (GPS, Wi-Fi, движение, время) в «присутствие в месте»
 *                            и решает, когда показать напоминание, без спама.
 * 3) learnRoutine(history) — находит повторяющиеся выходы из дома (например, прогулки с собакой)
 *                            и предсказывает следующий.
 * Работает и в браузере (window.Pomnyu), и в Node (module.exports) — для тестов.
 */
(function (root) {
  'use strict';

  const MIN = 60 * 1000;
  const HOUR = 60 * MIN;
  const DAY = 24 * HOUR;

  const PLACES = {
    park: { id: 'park', name: 'Парк', where: 'в парке' },
    library: { id: 'library', name: 'Библиотека', where: 'у библиотеки' },
    home: { id: 'home', name: 'Дом', where: 'дома', ssid: 'Home_5G' },
    shop: { id: 'shop', name: 'Магазин', where: 'у магазина' },
    work: { id: 'work', name: 'Работа', where: 'на работе', ssid: 'Office' }
  };

  // ---------- 1. Разбор фразы ----------

  const WEEKDAYS = [
    [/воскресень/, 0], [/понедельник/, 1], [/вторник/, 2], [/сред[уаы]/, 3],
    [/четверг/, 4], [/пятниц/, 5], [/суббот/, 6]
  ];

  // \b в JS не работает с кириллицей, поэтому границы слова задаём сами
  const B = '(?<![а-яёa-z0-9])', E = '(?![а-яёa-z0-9])';
  const ARRIVE = '(?:приду|вернусь|приеду|доберусь|окажусь|буду|зайду|подойду|появлюсь|подъеду|прибуду)';
  const PLACE_RULES = [
    { place: 'home', re: new RegExp(ARRIVE + '\\s+(?:домой|дома)|(?:как|когда)\\s+(?:буду\\s+)?дома|' + B + 'дома' + E + '|' + B + 'домой' + E) },
    { place: 'work', re: /на работ|с работ|в офис|из офиса/ },
    { place: 'shop', re: /магазин|супермаркет|в ленте|в пятёрочк|в пятерочк/ },
    { place: 'library', re: /библиотек/ },
    { place: 'park', re: /в парке|в парк(?![а-я])/ }
  ];
  const LEAVE_RE = /(?:выйду|уйду|буду\s+выходить|буду\s+уходить|уходя|перед\s+выходом|выходя|на\s+выходе|когда\s+пойду)/;
  const ROUTINE_RE = /перед\s+(?:вечерней\s+|утренней\s+)?прогулк/;

  function parseTime(t, now) {
    const base = new Date(now);
    let m;
    // «через 20 минут», «через 2 часа», «через полчаса», «через час»
    if ((m = t.match(/через\s+(полчаса|час|(\d+)\s*(минут[а-я]*|мин|час[а-я]*|дн[а-я]*|день|недел[а-я]*))/))) {
      let ms;
      if (m[1] === 'полчаса') ms = 30 * MIN;
      else if (m[1] === 'час') ms = HOUR;
      else {
        const n = +m[2], u = m[3];
        ms = /^мин/.test(u) ? n * MIN : /^час/.test(u) ? n * HOUR : /^нед/.test(u) ? n * 7 * DAY : n * DAY;
      }
      return { at: now + ms, exact: true, phrase: m[0] };
    }
    let dayShift = null, phrase = [];
    if ((m = t.match(/послезавтра/))) { dayShift = 2; phrase.push(m[0]); }
    else if ((m = t.match(/завтра/))) { dayShift = 1; phrase.push(m[0]); }
    else if ((m = t.match(/сегодня/))) { dayShift = 0; phrase.push(m[0]); }
    else {
      for (const [re, wd] of WEEKDAYS) {
        const w = t.match(re);
        if (w) { dayShift = (wd - base.getDay() + 7) % 7 || 7; phrase.push(w[0]); break; }
      }
    }
    let h = null, mi = 0;
    if ((m = t.match(/(?<![а-я])в\s+(\d{1,2})(?:[:.](\d{2})|\s+(\d{2})(?!\s*(?:минут|мин)))?(?:\s*(?:час[а-я]*|ч)(?![а-я]))?(?![\d])/))) {
      h = +m[1]; mi = +(m[2] || m[3] || 0); phrase.push(m[0]);
      if (/вечер|дня/.test(t) && h < 12) h += 12;
    } else if ((m = t.match(/утром/))) { h = 9; phrase.push(m[0]); }
    else if ((m = t.match(/днём|днем|в обед/))) { h = 13; phrase.push(m[0]); }
    else if ((m = t.match(/вечером/))) { h = 19; phrase.push(m[0]); }
    if (dayShift === null && h === null) return null;
    if (h === null || h > 23 || mi > 59) { h = 10; mi = 0; }
    const d = new Date(now);
    d.setHours(h, mi, 0, 0);
    if (dayShift !== null) d.setDate(d.getDate() + dayShift);
    else if (d.getTime() <= now) d.setDate(d.getDate() + 1);
    return { at: d.getTime(), exact: true, phrase: phrase.join(' ') };
  }

  const LIST_VERB = /(?:напомни(?:ть)?\s+)?(?:мне\s+)?(?:не\s+забыть\s+|нужно\s+|надо\s+)?(собрать(?:ся)?|взять|захватить|купить|положить|сложить|забрать|отнести|отдать|сделать|позвонить|оплатить|продлить|дать|проверить|полить|выключить)(?![а-яё])/;

  function cleanItem(s) {
    return s
      .replace(/^(?:и|а|ещё|еще|также|плюс|потом)\s+/i, '')
      .replace(/[.!?]+$/, '')
      .replace(/\s+/g, ' ')
      .trim();
  }

  function cap(s) { return s ? s[0].toUpperCase() + s.slice(1) : s; }

  function parseNote(text, now) {
    const raw = String(text || '').trim();
    const t = raw.toLowerCase().replace(/ё/g, 'е');
    let trigger = { type: 'none' };

    const time = parseTime(t, now);
    const isLeave = LEAVE_RE.test(t);
    const isRoutine = ROUTINE_RE.test(t);
    let place = null;
    for (const r of PLACE_RULES) if (r.re.test(t)) { place = r.place; break; }

    // «когда приду домой, собраться перед выходом» — это напоминание при приходе, а «перед выходом» — его содержание
    const ARR = new RegExp('(?:когда|как)\\s+' + ARRIVE);
    const arriveFirst = !!place && ARR.test(t) && t.search(ARR) < t.search(LEAVE_RE);

    if (isRoutine && !place) {
      trigger = { type: 'routine', routine: 'walk', place: 'home', leadMin: 10 };
      // «перед вечерней прогулкой» — только прогулки после 16:30, «утренней» — до полудня
      const part = /утренн/.test(t) ? 'morning' : /дневн/.test(t) ? 'day' : /вечерн/.test(t) ? 'evening' : null;
      if (part) trigger.part = part;
    }
    else if (isLeave && !arriveFirst) trigger = { type: 'leave', place: place || 'home' };
    else if (place) trigger = { type: 'arrive', place, dwellSec: 60 };
    if (time) trigger = trigger.type === 'none' ? { type: 'time', at: time.at } : Object.assign(trigger, { notBefore: time.at });

    // Список вещей: после двоеточия или после глагола «взять/собрать/купить…»
    let body = raw, verb = null;
    const cm = raw.match(/(?<!\d):(?!\d)/), colon = cm ? cm.index : -1; // «10:30» — не двоеточие списка
    const vm = t.match(LIST_VERB);
    if (vm) verb = vm[1];
    if (colon >= 0) body = raw.slice(colon + 1);
    else if (vm) body = raw.slice(vm.index + vm[0].length);

    // Убираем из тела фразы, относящиеся ко времени и месту
    const strip = [
      new RegExp(',?\\s*(?:когда|как)\\s+' + ARRIVE + '\\s+[а-яё]+(?:\\s+[а-яё]+)?', 'gi'),
      /,?\s*(?:когда|как)\s+(?:буду\s+)?(?:выйду|уйду|выходить|уходить)[^,]*/gi,
      /,?\s*перед\s+(?:вечерней\s+|утренней\s+)?(?:прогулкой|выходом)(?:\s+из\s+дома)?/gi,
      /,?\s*(?:в|во)\s+(?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)/gi,
      /,?\s*(?:через\s+\S+(?:\s+(?:минут[а-я]*|мин|час[а-я]*|дн[а-я]*|день|недел[а-я]*))?|послезавтра|завтра|сегодня|утром|днем|днём|вечером|в\s+\d{1,2}(?:[:.]\d{2})?(?:\s*(?:час[а-я]*|ч))?)(?=[\s,.]|$)/gi,
      /^\s*(?:с\s+собой|на\s+прогулку|в\s+дорогу)\s*/i
    ];
    for (const re of strip) body = body.replace(re, ' ');

    const rawItems = body
      .split(/\s*[,;\n]\s*|\s+и\s+(?=[а-яёa-z0-9])/i)
      .map(cleanItem)
      .filter(s => s && s.length > 1 && !/^(?:напомни|мне|надо|нужно|пожалуйста)$/i.test(s));
    const items = rawItems.map(cap);

    const titles = {
      собрать: 'Собрать с собой', собраться: 'Собраться', взять: 'Взять с собой', захватить: 'Взять с собой',
      положить: 'Положить', купить: 'Купить', забрать: 'Забрать', отнести: 'Отнести', отдать: 'Отдать'
    };
    let title;
    if (verb === 'собраться' && /перед\s+выходом/.test(t)) title = 'Собраться перед выходом';
    else if (/прогулк/.test(t) && /(собрат|взять|захват)/.test(t)) title = 'Собрать на прогулку';
    else if (verb && titles[verb] && items.length > 1) title = titles[verb];
    else if (items.length === 1) title = verb ? cap(verb) + ' ' + rawItems[0] : items[0];
    else title = cap(raw.split(/[,:.]/)[0]).slice(0, 60);

    const list = items.length > 1 ? items : [];
    return { title, items: list, trigger, raw };
  }

  function describeTrigger(tr, fmt) {
    const p = tr.place && PLACES[tr.place];
    const f = fmt || (ms => new Date(ms).toLocaleString('ru-RU', { day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' }));
    let s;
    switch (tr.type) {
      case 'arrive': s = 'Когда буду ' + p.where.replace(/^у /, 'у ') + ' (через ' + (tr.dwellSec || 60) + ' с после прихода)'; if (tr.place === 'home') s = 'Когда приду домой — через минуту после прихода'; break;
      case 'leave': s = 'Когда буду выходить: ' + p.name.toLowerCase(); if (tr.place === 'home') s = 'Когда буду выходить из дома'; break;
      case 'time': s = f(tr.at); break;
      case 'routine': s = 'За ' + tr.leadMin + ' мин до обычного выхода на ' + ({ morning: 'утреннюю ', day: 'дневную ', evening: 'вечернюю ' }[tr.part] || '') + 'прогулку'; break;
      default: s = 'Без напоминания (просто заметка)';
    }
    if (tr.notBefore && tr.type !== 'time') s += ', не раньше ' + f(tr.notBefore);
    return s;
  }

  // ---------- 3. Распорядок ----------

  // history: [{date:'YYYY-MM-DD', out:'HH:MM', back:'HH:MM', to:'park'}]
  function toMin(hm) { const [h, m] = hm.split(':').map(Number); return h * 60 + m; }
  function hm(min) { min = Math.round(min); return String(Math.floor(min / 60) % 24).padStart(2, '0') + ':' + String(min % 60).padStart(2, '0'); }

  function learnRoutine(history) {
    const outs = history.filter(v => v.to === 'park').map(v => toMin(v.out)).sort((a, b) => a - b);
    // Простая кластеризация: разрыв больше 3 часов — новый кластер
    const clusters = [];
    for (const m of outs) {
      const c = clusters[clusters.length - 1];
      if (c && m - c[c.length - 1] < 180) c.push(m); else clusters.push([m]);
    }
    const days = new Set(history.map(v => v.date)).size || 1;
    return clusters
      .filter(c => c.length >= Math.max(3, days * 0.4))
      .map(c => {
        const s = c.slice().sort((a, b) => a - b);
        const med = s[Math.floor(s.length / 2)];
        const q1 = s[Math.floor(s.length * 0.25)], q3 = s[Math.floor(s.length * 0.75)];
        return { label: med < 720 ? 'Утренняя прогулка' : 'Вечерняя прогулка', median: med, spread: Math.max(5, Math.round((q3 - q1) / 2)), count: c.length, share: c.length / days, hm: hm(med) };
      });
  }

  // type — тип дня («после ночной», «перед ночной», «выходной»…): при сменном графике
  // распорядок зависит от него, а не от дня недели. Слоты без type подходят любому дню.
  const PARTS = { morning: [0, 720], day: [660, 1020], evening: [990, 1440] };
  function nextRoutineDeparture(slots, now, type, part) {
    const d = new Date(now);
    const minNow = d.getHours() * 60 + d.getMinutes();
    const rng = PARTS[part];
    // короткий выгул «на бегу» перед сменой — не та прогулка, перед которой собираются или дают таблетку
    const cand = slots.filter(s => s.kind !== 'short' && (!type || !s.type || s.type === type) && (!rng || (s.median >= rng[0] && s.median < rng[1]))).map(s => ({ s, delta: s.median - s.spread - minNow })).filter(x => x.delta > -30).sort((a, b) => a.delta - b.delta)[0];
    if (!cand) return null;
    const at = new Date(now); at.setHours(0, 0, 0, 0);
    return { slot: cand.s, at: at.getTime() + (cand.s.median - cand.s.spread) * MIN };
  }

  // ---------- 2. Движок триггеров ----------

  class Engine {
    constructor(opts) {
      this.now = opts.now;                 // () => ms
      this.onNotify = opts.onNotify;       // (notification) => void
      this.onLog = opts.onLog || (() => {});
      this.cfg = Object.assign({
        confirmConf: 0.75,       // с какой уверенности считаем, что человек на месте
        leaveHysteresisSec: 120, // сколько нужно отсутствовать, чтобы засчитать «ушёл» (защита от мигания Wi-Fi)
        cooldownMin: 10,         // не чаще одного уведомления на место за 10 минут
        quietFrom: 23, quietTo: 7
      }, opts.cfg || {});
      this.notes = [];
      this.routine = [];
      this.dayType = opts.dayType || (() => null);   // () => тип текущего дня
      this.isQuiet = opts.isQuiet || null;           // (now) => true, если человек спит
      this.sig = { gpsPlace: null, gpsAcc: 30, ssid: null, activity: 'still' };
      this.presence = {};      // place -> {state:'away'|'arriving'|'here'|'leaving', since, conf}
      for (const id in PLACES) this.presence[id] = { state: 'away', since: 0, conf: 0 };
      this.lastNotified = {};  // place -> ms
    }

    log(kind, text) { this.onLog({ t: this.now(), kind, text }); }

    setNotes(notes) { this.notes = notes; }
    setRoutine(slots) { this.routine = slots; }

    // Уверенность «я в месте X» из всех сигналов
    confidence(place) {
      const p = PLACES[place];
      let c = 0;
      if (this.sig.gpsPlace === place) c = Math.max(c, this.sig.gpsAcc <= 30 ? 0.8 : this.sig.gpsAcc <= 100 ? 0.6 : 0.35);
      if (p.ssid && this.sig.ssid === p.ssid) c = Math.max(c, 0.95);
      if (c > 0 && this.sig.gpsPlace === place && p.ssid && this.sig.ssid === p.ssid) c = 0.99;
      // проезжаем мимо — не считаем; но если телефон уже поймал Wi-Fi этого места, мы точно внутри
      // (распознавание активности часто «залипает» на «едет» ещё несколько минут после поездки)
      if (this.sig.activity === 'in_vehicle' && !this.onWifi(place)) c *= 0.4;
      return Math.round(c * 100) / 100;
    }

    onWifi(place) { const p = PLACES[place]; return !!(p && p.ssid && this.sig.ssid === p.ssid); }

    signal(s) {
      if (s.type === 'gps') {
        this.sig.gpsPlace = s.place; this.sig.gpsAcc = s.accuracy;
        this.log('gps', s.place ? 'GPS: внутри геозоны «' + PLACES[s.place].name + '», точность ±' + s.accuracy + ' м' : 'GPS: вне всех геозон');
      } else if (s.type === 'wifi') {
        this.sig.ssid = s.ssid;
        this.log('wifi', s.ssid ? 'Wi-Fi: подключено к ' + s.ssid : 'Wi-Fi: отключено');
      } else if (s.type === 'motion') {
        this.sig.activity = s.activity;
        this.log('motion', 'Движение: ' + ({ still: 'на месте', walking: 'идёт пешком', in_vehicle: 'едет' })[s.activity]);
      }
      this.tick();
    }

    tick() {
      const now = this.now();
      for (const id in PLACES) this.updatePresence(id, now);
      this.evaluate(now);
    }

    updatePresence(id, now) {
      const pr = this.presence[id];
      const conf = this.confidence(id);
      pr.conf = conf;
      const inside = conf >= this.cfg.confirmConf;
      if (pr.state === 'away' && conf > 0) {
        pr.state = 'arriving'; pr.since = now;
        this.log('presence', '«' + PLACES[id].name + '»: похоже, пришли (уверенность ' + conf + '). Ждём подтверждения');
      } else if (pr.state === 'arriving') {
        if (conf === 0) { pr.state = 'away'; this.log('presence', '«' + PLACES[id].name + '»: сигнал пропал до подтверждения — прошли мимо'); }
        else if (inside) { pr.state = 'here'; pr.since = now; pr.arrivedAt = now; this.log('presence', '«' + PLACES[id].name + '»: присутствие подтверждено (' + conf + ')'); }
        else if (conf >= 0.5 && this.sig.activity === 'still' && now - pr.since >= 45000) {
          // Wi-Fi нет, но GPS держится 45 с и человек стоит на месте — тоже считаем, что пришёл
          pr.state = 'here'; pr.since = now; pr.arrivedAt = now;
          this.log('presence', '«' + PLACES[id].name + '»: GPS держится 45 с, вы не двигаетесь — присутствие подтверждено');
        }
      } else if (pr.state === 'here' && conf === 0) {
        pr.state = 'leaving'; pr.since = now;
        this.log('presence', '«' + PLACES[id].name + '»: сигналы пропали, проверяем, ушли ли');
        this.fireLeave(id, now);
      } else if (pr.state === 'leaving') {
        if (conf > 0) { pr.state = 'here'; this.log('presence', '«' + PLACES[id].name + '»: всё ещё здесь (Wi-Fi мигнул)'); }
        else if (now - pr.since >= this.cfg.leaveHysteresisSec * 1000) { pr.state = 'away'; pr.since = now; this.log('presence', '«' + PLACES[id].name + '»: ушли'); }
      }
    }

    isHere(id) { const s = this.presence[id].state; return s === 'here'; }

    quiet(now) {
      if (this.isQuiet) return this.isQuiet(now);
      const h = new Date(now).getHours();
      return this.cfg.quietFrom > this.cfg.quietTo ? (h >= this.cfg.quietFrom || h < this.cfg.quietTo) : (h >= this.cfg.quietFrom && h < this.cfg.quietTo);
    }

    pending() { return this.notes.filter(n => n.status === 'active'); }

    evaluate(now) {
      const due = [];
      for (const n of this.pending()) {
        const tr = n.trigger;
        if (n.snoozeUntil && now < n.snoozeUntil) continue;
        if (tr.notBefore && now < tr.notBefore) continue;
        if (n.snoozeUntil && now >= n.snoozeUntil) { due.push({ n, why: 'Отложенное напоминание' }); continue; }
        if (tr.type === 'time' && now >= tr.at) due.push({ n, why: 'Наступило время' });
        if (tr.type === 'arrive') {
          const pr = this.presence[tr.place];
          const dwell = (tr.dwellSec || 60) * 1000;
          // напоминаем только о приходах ПОСЛЕ создания заметки, и только если человек задержался
          if (pr.state === 'here' && pr.arrivedAt >= n.created - 1 && now - pr.arrivedAt >= dwell && (this.sig.activity !== 'in_vehicle' || this.onWifi(tr.place))) {
            due.push({ n, why: 'Вы ' + PLACES[tr.place].where + ' уже ' + Math.round((now - pr.arrivedAt) / 1000) + ' с' });
          } else if (pr.state === 'here' && pr.arrivedAt >= n.created - 1 && !n._waitLogged) {
            n._waitLogged = pr.arrivedAt;
            this.log('wait', '«' + n.title + '»: ждём ' + (tr.dwellSec || 60) + ' с, чтобы вы успели войти и раздеться');
          }
        }
        if (tr.type === 'routine') {
          const nx = nextRoutineDeparture(this.routine, now, this.dayType(now), tr.part);
          if (nx && now >= nx.at - tr.leadMin * MIN && now < nx.at + 30 * MIN) {
            // та же пауза 60 с после прихода, что и у «когда приду»: тогда обе заметки уходят одним уведомлением
            const home = this.presence.home;
            if (this.isHere('home') && now - home.arrivedAt >= 60 * 1000) due.push({ n, why: 'Обычно в ' + nx.slot.hm + ' вы выходите на прогулку' + (nx.slot.to || '') });
            else if (!n._routineMissLogged) { n._routineMissLogged = true; this.log('wait', '«' + n.title + '»: время прогулки, но вы не дома — напомню, когда вернётесь'); }
          }
        }
      }
      if (!due.length) return;

      // Тихие часы: точное время пользователь задал сам — показываем; остальное ждёт утра
      const ready = due.filter(d => d.n.trigger.type === 'time' || !this.quiet(now));
      if (ready.length < due.length && !this._quietLogged) { this._quietLogged = true; this.log('wait', 'Тихие часы: часть напоминаний подождёт до ' + this.cfg.quietTo + ':00'); }
      if (!ready.length) return;

      // Анти-спам: собираем всё, что сработало одновременно, в ОДНО уведомление на место
      const groups = {};
      for (const d of ready) {
        const key = d.n.trigger.place || 'time';
        (groups[key] = groups[key] || []).push(d);
      }
      for (const key in groups) {
        if (key !== 'time' && this.lastNotified[key] && now - this.lastNotified[key] < this.cfg.cooldownMin * MIN && !groups[key].every(d => d.n.snoozeUntil)) {
          if (this._coolLogged !== this.lastNotified[key]) {
            this._coolLogged = this.lastNotified[key];
            this.log('wait', 'Анти-спам: недавно уже напоминали здесь, следующее уведомление не раньше ' + new Date(this.lastNotified[key] + this.cfg.cooldownMin * MIN).toTimeString().slice(0, 5));
          }
          continue;
        }
        // Подтягиваем «скоро понадобится»: если через 15 минут сработает заметка-распорядок для этого места,
        // показываем её сейчас вместе с остальными, чтобы не беспокоить дважды
        if (key !== 'time' && this.isHere(key)) {
          for (const n of this.pending()) {
            if (n.trigger.type !== 'routine' || n.trigger.place !== key || groups[key].some(d => d.n === n)) continue;
            const nx = nextRoutineDeparture(this.routine, now, this.dayType(now), n.trigger.part);
            if (nx && nx.at - n.trigger.leadMin * MIN - now <= 15 * MIN && nx.at - now > -30 * MIN) {
              groups[key].push({ n, why: '' });
              this.log('wait', '«' + n.title + '» понадобится в ближайшие 15 минут — присоединяю к этому уведомлению');
            }
          }
        }
        this.lastNotified[key] = now;
        const list = groups[key];
        list.forEach(d => { d.n.status = 'notified'; d.n.notifiedAt = now; d.n.snoozeUntil = null; });
        this.log('notify', 'Уведомление: ' + list.map(d => '«' + d.n.title + '»').join(', ') + ' — ' + list[0].why);
        this.onNotify({ notes: list.map(d => d.n), why: list[0].why, place: key, t: now });
      }
    }

    fireLeave(id, now) {
      const list = this.pending().filter(n => n.trigger.type === 'leave' && n.trigger.place === id && !(n.trigger.notBefore && now < n.trigger.notBefore));
      if (!list.length) return;
      list.forEach(n => { n.status = 'notified'; n.notifiedAt = now; });
      this.log('notify', 'Уведомление при выходе: ' + list.map(n => '«' + n.title + '»').join(', '));
      this.onNotify({ notes: list, why: 'Вы выходите: ' + PLACES[id].name.toLowerCase(), place: id, t: now, leaving: true });
    }
  }

  // Вещи с условием погоды: «синтезатор (если нет дождя)», «зонт (если дождь)».
  // rain: true / false — по прогнозу; null — погода неизвестна, показываем условие как есть
  const DRY_RE = /\s*\(?\s*если\s+(?:нет|не\s+будет|не\s+идёт|не\s+идет)\s+дожд[а-яё]*\s*\)?/i;
  const WET_RE = /\s*\(?\s*если\s+(?:будет\s+|идёт\s+|идет\s+)?дожд[а-яё]*\s*\)?/i;
  function itemsForWeather(items, rain) {
    const take = [], skip = [];
    for (const it of items) {
      const dry = DRY_RE.test(it), wet = !dry && WET_RE.test(it);
      const bare = it.replace(dry ? DRY_RE : WET_RE, '').trim();
      if (!dry && !wet) take.push(it);
      else if (rain == null) take.push(it);
      else if ((dry && !rain) || (wet && rain)) take.push(bare);
      else skip.push(bare);
    }
    return { take, skip };
  }

  const api = { itemsForWeather, PLACES, parseNote, parseTime, describeTrigger, learnRoutine, nextRoutineDeparture, Engine, hm, MIN, HOUR, DAY };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.Pomnyu = api;
})(typeof self !== 'undefined' ? self : this);
