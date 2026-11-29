// Страница настроек часов (открывается по http://<IP часов>/ или http://claudeclock.local/).
#pragma once
#include <pgmspace.h>

static const char PAGE_HTML[] PROGMEM = R"HTML(<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>ClaudeClock</title>
<style>
:root{--bg:#f4f2ef;--card:#fff;--ink:#1c1a17;--mut:#6f6860;--line:#e4dfd8;--acc:#d9703c}
@media(prefers-color-scheme:dark){:root{--bg:#100e0c;--card:#1c1916;--ink:#f5ecde;--mut:#9e9488;--line:#2e2924;--acc:#e8804a}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.4 system-ui,sans-serif}
main{max-width:520px;margin:0 auto;padding:16px}h1{font-size:20px;margin:4px 0 4px}p.s{color:var(--mut);margin:0 0 16px;font-size:14px}
section{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:14px;margin-bottom:12px}
h2{font-size:14px;color:var(--mut);margin:0 0 10px;font-weight:600}
label{display:block;font-size:14px;color:var(--mut);margin:8px 0 4px}
input,select{width:100%;padding:10px;border:1px solid var(--line);border-radius:10px;background:transparent;color:var(--ink);font:inherit}
.row{display:flex;gap:8px}.row>*{flex:1;min-width:0}
.scr{display:grid;grid-template-columns:1fr 90px;gap:8px;align-items:center;margin:6px 0}
.scr label{margin:0;display:flex;gap:8px;align-items:center;color:var(--ink)}.scr input[type=checkbox]{width:auto}
button{padding:12px 14px;border-radius:10px;border:1px solid var(--line);background:transparent;color:var(--ink);font:inherit;font-weight:600;cursor:pointer}
button.p{background:var(--acc);border-color:var(--acc);color:#1a1207;width:100%}
.btns{display:flex;gap:8px;flex-wrap:wrap}.btns button{flex:1}
#msg{min-height:20px;font-size:14px;color:var(--mut);margin-top:8px}
a{color:var(--acc)}
</style></head><body><main>
<h1>ClaudeClock</h1><p class="s" id="st">загрузка…</p>
<section><h2>Экран сейчас</h2><div class="btns">
<button onclick="go(0)">Часы</button><button onclick="go(1)">Прогноз</button><button onclick="go(2)">Claude</button></div></section>
<section><h2>Город и время</h2>
<label>Город</label><div class="row"><input id="city"><button type="button" onclick="geo()">Найти</button></div>
<div class="row"><div><label>Широта</label><input id="lat" inputmode="decimal"></div><div><label>Долгота</label><input id="lon" inputmode="decimal"></div></div>
<label>Часовой пояс (POSIX)</label><select id="tzs" onchange="if(this.value)tz.value=this.value">
<option value="">— выбрать —</option><option value="IST-2IDT,M3.4.4/26,M10.5.0">Израиль</option>
<option value="MSK-3">Москва</option><option value="EET-2EEST,M3.5.0/3,M10.5.0/4">Киев, Рига</option>
<option value="CET-1CEST,M3.5.0,M10.5.0/3">Берлин, Прага</option><option value="UTC0">UTC</option></select>
<input id="tz" style="margin-top:6px"></section>
<section><h2>Экраны: показывать и сколько секунд</h2>
<div class="scr"><label><input type="checkbox" id="on0">Часы и погода сегодня</label><input id="sec0" type="number" min="3"></div>
<div class="scr"><label><input type="checkbox" id="on1">Погода на 3 дня</label><input id="sec1" type="number" min="3"></div>
<div class="scr"><label><input type="checkbox" id="on2">Лимиты Claude</label><input id="sec2" type="number" min="3"></div>
<p class="s" style="margin:8px 0 0">Касание кнопки сверху — следующий экран.</p></section>
<section><h2>Яркость</h2>
<div class="row"><div><label>Днём, %</label><input id="br" type="number" min="0" max="100"></div>
<div><label>Ночью, %</label><input id="nbr" type="number" min="0" max="100"></div></div>
<div class="row"><div><label>Ночь с, ч</label><input id="nf" type="number" min="0" max="23"></div>
<div><label>до, ч</label><input id="nt" type="number" min="0" max="23"></div></div></section>
<section><h2>Связь с компьютером</h2>
<label>Пароль для данных Claude (необязательно; тот же — в config.json на компьютере)</label><input id="token" maxlength="32"></section>
<button class="p" onclick="save()">Сохранить</button><div id="msg"></div>
<p class="s" style="margin-top:16px">Обновить прошивку: <a href="/update">/update</a> · API: <a href="/api/info">/api/info</a></p>
</main><script>
const $=id=>document.getElementById(id);const F=['city','lat','lon','tz','br','nbr','nf','nt','token'];
function msg(t){$('msg').textContent=t}
async function load(){const s=await (await fetch('/api/settings')).json();
F.forEach(k=>$(k).value=s[k]??'');for(let i=0;i<3;i++){$('on'+i).checked=!!s.on[i];$('sec'+i).value=s.sec[i]}
const i=await (await fetch('/api/info')).json();
$('st').textContent=`прошивка ${i.v} · ${i.ip} · погода: ${i.weather?'есть':'нет'} · Claude: ${i.claude_age<0?'нет данных':i.claude_age+' мин назад'}`}
async function save(){const b={on:[0,1,2].map(i=>$('on'+i).checked?1:0),sec:[0,1,2].map(i=>+$('sec'+i).value||10)};
F.forEach(k=>b[k]=$(k).value);
const r=await fetch('/api/settings',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b)});
msg(r.ok?'Сохранено':'Ошибка: '+await r.text());load()}
async function geo(){msg('ищу…');try{const r=await (await fetch('https://geocoding-api.open-meteo.com/v1/search?count=1&language=ru&name='+encodeURIComponent($('city').value))).json();
const g=r.results&&r.results[0];if(!g)return msg('не нашёл');$('lat').value=g.latitude.toFixed(4);$('lon').value=g.longitude.toFixed(4);$('city').value=g.name;msg(g.name+', '+(g.country||'')+' — не забудьте «Сохранить»')}catch(e){msg('поиск недоступен, введите координаты вручную')}}
function go(n){fetch('/api/screen?n='+n)}
load().catch(()=>msg('нет связи с часами'));
</script></body></html>)HTML";
