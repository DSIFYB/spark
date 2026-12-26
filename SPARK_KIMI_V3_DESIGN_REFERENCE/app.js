'use strict';

const $ = id => document.getElementById(id);
const icon = (name, cls = '') => '<svg class="' + cls + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>';
const esc = value => String(value).replace(/[&<>"']/g, ch => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'})[ch]);
const by = (key, value) => document.querySelectorAll('[' + key + '="' + value + '"]');
const supportsDialog = typeof HTMLDialogElement !== 'undefined';
const sheet = $('sheet'), thread = $('thread'), inner = $('thread-inner'), draft = $('draft');
const settings = {theme: 'dark', size: 'normal'};
try {
  const preferred = localStorage.getItem('spark-demo-theme');
  if (['light','dark','system'].includes(preferred)) settings.theme = preferred;
  const size = localStorage.getItem('spark-demo-size');
  if (['normal','large'].includes(size)) settings.size = size;
} catch (_) {}
const dark = matchMedia('(prefers-color-scheme: dark)');
function applySettings() {
  const chosen = settings.theme === 'system' ? dark.matches ? 'dark' : 'light' : settings.theme;
  document.documentElement.dataset.theme = chosen;
  document.documentElement.style.setProperty('--body-size', settings.size === 'large' ? '18px' : '16px');
  document.querySelector('meta[name="theme-color"]').content = chosen === 'dark' ? '#141517' : '#f7f8f9';
}
dark.addEventListener?.('change', applySettings);
applySettings();

const makeChat = (mode, title, sample = '') => ({mode,title,sample,draft:'',web:false,files:[],messages:[],scroll:0});
const chats = new Map([
  ['cell',makeChat('chat','Что такое клетка?','cell')],
  ['mitosis',makeChat('work','Памятка по митозу','mitosis')],
  ['agent',makeChat('agent','Личный агент','agent')]
]);
let current = 'cell', lastChat = 'cell', lastWork = 'mitosis', nextId = 0;
let panel = '', noticeHandle;
const active = () => chats.get(current);
function notice(message) {
  const el = $('notice');
  clearTimeout(noticeHandle);
  el.textContent = message;
  el.classList.add('visible');
  noticeHandle = setTimeout(() => {el.classList.remove('visible'); el.textContent = '';}, 2500);
}
function row(name, label, action, attrs = '', tail = '') {
  return '<button class="list-row" type="button" data-action="' + action + '" ' + attrs + '>' +
    icon(name) + '<span class="grow">' + label + '</span>' + tail + '</button>';
}
const user = text => '<p class="user-message">' + esc(text) + '</p>';
function replyActions(sample = '') {
  const available = sample === 'cell' || sample === 'mitosis';
  return '<div class="reply-actions">' +
    (available ? '<button class="icon-button" data-action="copy" type="button" aria-label="Скопировать ответ">' + icon('copy') + '</button>' : '') +
    '<button class="icon-button" data-panel="answer" type="button" aria-label="Действия с ответом">' + icon('more') + '</button></div>';
}
// A compact 5×7 physical-style display. Off-pixels remain very faintly visible.
const matrixGlyphs = {
  '0': ['01110','10001','10001','10001','10001','10001','01110'],
  '1': ['00100','01100','00100','00100','00100','00100','01110'],
  '2': ['01110','10001','00001','00010','00100','01000','11111'],
  '3': ['11110','00001','00001','01110','00001','00001','11110'],
  '4': ['00010','00110','01010','10010','11111','00010','00010'],
  '5': ['11111','10000','10000','11110','00001','00001','11110'],
  '6': ['01110','10000','10000','11110','10001','10001','01110'],
  '7': ['11111','00001','00010','00100','01000','01000','01000'],
  '8': ['01110','10001','10001','01110','10001','10001','01110'],
  '9': ['01110','10001','10001','01111','00001','00001','01110'],
  ':': ['0','0','1','0','1','0','0'],
  '+': ['00000','00100','00100','11111','00100','00100','00000'],
  '-': ['00000','00000','00000','11111','00000','00000','00000']
};
function matrixDigits(value) {
  let x=0, dots='';
  for (const digit of String(value)) {
    const glyph=matrixGlyphs[digit];
    if (!glyph) continue;
    const cols=glyph[0].length;
    glyph.forEach((row,y)=> Array.from(row).forEach((on,col) => {
      dots += '<circle cx="' + (x+col*4+2) + '" cy="' + (y*4+2) + '" r="1.22" class="matrix-' + (on==='1'?'on':'off') + '"/>';
    }));
    x += cols*4 + 5;
  }
  return '<svg class="matrix-display" aria-hidden="true" focusable="false" viewBox="0 0 ' + Math.max(1,x-5) + ' 28" xmlns="http://www.w3.org/2000/svg">' + dots + '</svg>';
}
function workDisplay() {
  return '<span class="work-signal" aria-hidden="true"><span class="signal-dot"></span></span>';
}
function forecastDemo() {
  const values = [-4,-3,0,2,1,-1];
  const hours = ['07','09','11','13','15','17'];
  return '<section class="weather-example" aria-label="Демонстрационные погодные данные"><p class="weather-demo-label">ДЕМО · НЕ АКТУАЛЬНЫЙ ПРОГНОЗ</p><div class="weather-number" aria-label="Минус четыре градуса">' +
    matrixDigits('-4') + '<span>°C</span></div><div class="weather-chart" role="list" aria-label="Пример изменения температуры по часам">' +
    values.map((v,i)=>'<div class="weather-column" role="listitem" aria-label="' + hours[i] + ':00, ' + v + ' градусов"><span>' + (v>0?'+':'')+v + '°</span><i style="--height:' + (18+(v+4)*8) + 'px;--bar-color:' + (v>0?'var(--positive)':'var(--negative)') + '"></i><small>' + hours[i] + ':00</small></div>').join('') +
    '</div></section>';
}
function sampleBody(chat) {
  function context(title) {
    return '<p class="thread-info">' + icon('files') + 'Биология <span class="thread-divider" aria-hidden="true">/</span><span class="thread-name">' + esc(title) + '</span></p>';
  }
  if (chat.sample === 'cell') return context(chat.title) +
    user('Что такое клетка? Объясни коротко.') +
    '<article class="answer"><h1>Клетка — единица жизни</h1>' +
    '<p>Клетка — мельчайшая часть живого организма. Она получает энергию, растёт и выполняет работу, от которой зависит жизнь организма.</p>' +
    '<p><strong>Мембрана</strong> отделяет клетку от среды, <strong>цитоплазма</strong> — место основных процессов, а <strong>ДНК</strong> хранит наследственную информацию.</p>' +
    '<p class="notes"><strong>Например:</strong> мышечная клетка сокращается, а нервная передаёт сигналы.</p></article>' + replyActions('cell');
  if (chat.sample === 'mitosis') return context(chat.title) +
    user('Сделай короткую памятку по митозу, которую можно открыть как страницу.') +
    '<article class="answer"><h1>Памятка по митозу</h1>' +
    '<p>Четыре этапа деления в одном файле. В конце — короткая шпаргалка для повторения.</p>' +
    '<button class="artifact" data-panel="artifact" type="button"><span class="file-mark">' + icon('file') + '</span><span class="artifact-text"><strong>Митоз</strong><small>mitosis.html · локальный файл</small></span>' + icon('chevron') + '</button>' +
    '<button class="work-state" data-panel="work-details" type="button">' + workDisplay() + '<span>Файл готов · 2 действия</span>' + icon('chevron','chevron') + '</button></article>' +
    replyActions('mitosis');
  if (chat.sample === 'agent') return '<div class="agent-intro" id="agent-intro">' + icon('flame','flame') + '<span id="agent-status">Готов помочь</span></div>' +
    user('Поставь таймер на 5 минут.') +
    '<article class="answer"><p>Здесь можно запустить таймер на пять минут. Он работает в этой вкладке.</p></article>' +
    '<section class="timer" id="timer" aria-label="Таймер на пять минут"><div class="timer-top"><h2 class="timer-title">Таймер</h2><span class="timer-indicator" aria-hidden="true"><span class="signal-dot"></span></span></div><div class="timer-display"><output class="sr-only" id="time" aria-live="off">05:00</output><div class="timer-number" id="timer-digits" aria-hidden="true"></div></div><div class="timer-meter" id="timer-meter" aria-hidden="true"></div><p class="timer-status" id="timer-status"></p><div class="timer-actions"><button data-action="timer-toggle" type="button" id="timer-toggle">Запустить</button><button data-action="timer-cancel" type="button" id="timer-cancel" hidden>Отменить</button></div></section>' +
    '<button class="schedule-row" data-panel="schedule" type="button">' + icon('sun') + '<span class="schedule-text"><strong>Утренний прогноз</strong><small id="schedule-label">Пример расписания · завтра в 07:00</small></span>' + icon('chevron') + '</button>';
  if (chat.messages.length) return '';
  const work = chat.mode === 'work';
  return '<section class="empty"><h1>' + (work ? 'Новая задача' : 'Новый диалог') + '</h1><p>' + (work ? 'Опишите результат, который нужен.' : 'С чего начнём?') + '</p>' +
    '<button type="button" data-action="suggest" data-value="' + (work ? 'Сделай памятку по этапам митоза.' : 'Объясни разницу между митозом и мейозом.') + '">' + icon(work ? 'file' : 'chat') + (work ? 'Подготовить памятку' : 'Разобрать тему') + '</button></section>';
}
function setCurrentState() {
  const mode = active().mode;
  $('mode-title').textContent = {chat:'Чат',work:'Work',agent:'Агент'}[mode];
  for (const button of document.querySelectorAll('[data-destination]')) {
    if (mode === button.dataset.destination) button.setAttribute('aria-current','page');
    else button.removeAttribute('aria-current');
  }
  const action = document.querySelector('[data-action="new"]');
  action.hidden = mode === 'agent';
  draft.placeholder = mode === 'agent' ? 'Сообщение агенту' : mode === 'work' ? 'Описать задачу' : 'Сообщение';
}
function renderThread(restore = false, goBottom = false) {
  const chat = active();
  inner.innerHTML = sampleBody(chat) + chat.messages.map(m => {
    if (m.role === 'user') return user(m.text);
    return '<article class="answer demo-reply"><span class="micro-label">Демонстрация</span><p>' + esc(m.text) + '</p></article>';
  }).join('');
  updateTimer();
  syncSchedule();
  if (goBottom) thread.scrollTop = thread.scrollHeight;
  else if (restore) thread.scrollTop = chat.scroll;
}
function renderDock() {
  const chat = active();
  $('tool-state').hidden = !chat.web;
  $('web-button').setAttribute('aria-pressed',String(chat.web));
  $('attachments').hidden = !chat.files.length;
  $('attachments').innerHTML = chat.files.map((file,i) =>
    '<div class="attachment-chip">' + icon('file') + '<span>' + esc(file) + '</span><button type="button" data-action="remove-file" data-index="' + i + '" aria-label="Убрать вложение ' + esc(file) + '">' + icon('close') + '</button></div>'
  ).join('');
  syncDraft();
}
function syncDraft() {
  const chat = active();
  if (draft.value !== chat.draft) draft.value = chat.draft;
  draft.style.height = '44px';
  draft.style.height = Math.min(118,Math.max(44,draft.scrollHeight)) + 'px';
  $('send').disabled = !(chat.draft.trim() || chat.files.length);
}
function switchTo(id) {
  if (!chats.has(id)) return;
  if (id === current) {closeSheet(); return;}
  active().scroll = thread.scrollTop;
  current = id;
  if (active().mode === 'chat') lastChat = id;
  if (active().mode === 'work') lastWork = id;
  closeSheet();
  setCurrentState(); renderThread(true); renderDock();
}
function newThread() {
  const mode = active().mode;
  if (mode === 'agent') return;
  const id = 'new-' + (++nextId);
  chats.set(id,makeChat(mode, mode === 'work' ? 'Новая задача' : 'Новый диалог'));
  switchTo(id);
  draft.focus();
}
draft.addEventListener('input', () => {active().draft = draft.value; syncDraft();});
draft.addEventListener('keydown',e => {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {e.preventDefault(); $('composer').requestSubmit();}
});
$('composer').addEventListener('submit',e => {
  e.preventDefault();
  const chat = active(), value = chat.draft.trim();
  if (!value && !chat.files.length) return;
  chat.messages.push({role:'user',text:[value,...chat.files].filter(Boolean).join('\n')});
  if (!chat.sample && chat.messages.length === 1) chat.title = value ? value.slice(0,40) : chat.files[0];
  const command = value.toLocaleLowerCase('ru').replace(/[.!?]+$/,'').trim();
  let text = chat.web ? 'Поиск выбран. В этом прототипе запросы не отправляются в интернет.' :
    'Это интерактивный макет. Сообщение осталось в этом диалоге и не отправлялось модели.';
  if (chat.mode === 'agent') {
    if (['запусти таймер','таймер 5 минут','поставь таймер на 5 минут','поставь таймер на пять минут'].includes(command)) {
      if (timer.deadline) text = 'Таймер уже идёт в этой вкладке.';
      else {startTimer();text = 'Таймер запущен в этой вкладке.';}
    } else if (['отключить','отмени таймер','останови таймер','отключи таймер'].includes(command)) {
      text = timer.state === 'finished' ? 'Таймер уже закончился.' : timer.state === 'ready' || timer.state === 'cancelled' ?
        'Активного таймера нет.' : 'Таймер отменён.';
      if (timer.state === 'running' || timer.state === 'paused') cancelTimer();
    }
  }
  chat.messages.push({role:'assistant',text});
  chat.draft = ''; chat.files = []; renderDock(); renderThread(false,true);
});
$('pick-file').addEventListener('change',e => {
  const names = Array.from(e.currentTarget.files, f => f.name).slice(0,5);
  active().files = [...active().files,...names].slice(0,5);
  e.currentTarget.value = '';
  renderDock();
});

const timer = {ms:300000,deadline:0,state:'ready'};
let scheduled = true;
function startTimer() {
  if (timer.ms <= 0 || timer.state === 'cancelled') timer.ms = 300000;
  timer.deadline = Date.now() + timer.ms;
  timer.state = 'running';
  updateTimer();
}
function cancelTimer() {
  timer.deadline = 0; timer.ms = 300000; timer.state = 'cancelled'; updateTimer();
}
function updateTimer() {
  const wasRunning = timer.state === 'running';
  if (timer.deadline) {
    timer.ms = Math.max(0,timer.deadline-Date.now());
    if (!timer.ms) {timer.deadline=0; timer.state='finished';}
  }
  if (wasRunning && timer.state === 'finished') notice('Пять минут прошли');
  if (!$('timer')) return;
  const seconds = Math.ceil(timer.ms/1000);
  const time = String(Math.floor(seconds/60)).padStart(2,'0') + ':' + String(seconds%60).padStart(2,'0');
  if ($('time').value !== time) $('time').value=time;
  const digits = $('timer-digits');
  if (digits && digits.dataset.value !== time) {
    digits.innerHTML = matrixDigits(time); digits.dataset.value = time;
  }
  const meter = $('timer-meter'), remaining = Math.ceil(timer.ms/10000);
  if (meter && meter.dataset.value !== String(remaining)) {
    meter.dataset.value=String(remaining);
    meter.innerHTML = Array.from({length:30},(_,i)=>'<span class="' + (i<remaining?'filled':'') + '"></span>').join('');
  }
  $('timer').dataset.running = String(timer.state==='running');
  const mascotStatus = {ready:'Готов помочь',running:'Слежу за временем',paused:'Таймер на паузе',finished:'Таймер завершён',cancelled:'Готов помочь'};
  $('agent-intro').dataset.running = String(timer.state==='running');
  $('agent-intro').dataset.state = timer.state;
  if ($('agent-status').textContent !== mascotStatus[timer.state]) $('agent-status').textContent = mascotStatus[timer.state];
  const phrases = {ready:'5 минут',running:'Идёт отсчёт',paused:'Пауза',finished:'Время вышло',cancelled:'Отменён'};
  const labels = {ready:'Запустить',running:'Пауза',paused:'Продолжить',finished:'Запустить снова',cancelled:'Запустить снова'};
  if ($('timer-status').textContent !== phrases[timer.state]) $('timer-status').textContent = phrases[timer.state];
  if ($('timer-toggle').textContent !== labels[timer.state]) $('timer-toggle').textContent = labels[timer.state];
  $('timer-cancel').hidden = !['running','paused'].includes(timer.state);
}
setInterval(updateTimer,200);
function syncSchedule() {if ($('schedule-label')) $('schedule-label').textContent=scheduled?'Пример расписания · завтра в 07:00':'Пример расписания · отключено';}

function contentFor(name) {
  const mode = active().mode;
  if (name === 'history' || name === 'project') {
    const project = name === 'project';
    const projectRows = Array.from(chats).filter(([,c])=>c.mode!=='agent' && (!project || !!c.sample)).map(([id,c])=>
      row(c.mode==='work'?'work':'chat',esc(c.title),'open-chat','data-id="' + id + '" data-history-row',
          c.mode==='work'?'<small>Work</small>':'')
    ).join('');
    return [project ? 'Биология' : 'Диалоги',
      (!project ? '<p class="list-title">Проекты</p>' + row('files','Биология','panel-project','',icon('chevron','tail')) +
        '<label class="history-search">' + icon('search') + '<input id="history-search" type="search" aria-label="Найти диалог" placeholder="Найти диалог"></label>' : '') +
      '<p class="list-title">' + (project?'Диалоги проекта':'Недавние') + '</p>' + projectRows + '<p id="empty-history" hidden>Диалоги не найдены.</p>' +
      (!project ? row('settings','Настройки','panel-settings','',icon('chevron','tail')) : row('menu','Все диалоги','panel-history'))
    ];
  }
  if (name === 'tools') return ['Инструменты',row('attach','Прикрепить файл','attach') +
    row('globe','Поиск в интернете','web','',active().web ? icon('check','tail'):'') +
    row('files','Файлы диалога','panel-files','',icon('chevron','tail')) + '<p class="demo-foot">Файлы не загружаются на сервер. Поиск показан как элемент интерфейса.</p>'];
  if (name === 'files') {
    let list = active().sample === 'mitosis' ? row('file','Митоз <small>HTML</small>','panel-artifact','',icon('chevron','tail')) : '';
    list += active().files.map(file => '<div class="list-row">' + icon('file') + '<span class="grow">' + esc(file) + '</span><small>Черновик</small></div>').join('');
    return ['Файлы диалога',list || '<p>Здесь появятся вложения и файлы из ответов.</p>'];
  }
  if (name === 'artifact' || name === 'artifact-full') {
    const full = name === 'artifact-full';
    return ['Митоз','<iframe class="artifact-preview" src="mitosis.html" sandbox title="Предпросмотр памятки по митозу"></iframe>' +
      '<div class="file-actions"><a class="file-download" href="mitosis.html" download="mitosis.html">' + icon('download') + 'Скачать HTML</a>' +
      '<button class="file-download file-expand" data-panel="' + (full ? 'artifact' : 'artifact-full') + '" type="button">' + icon(full ? 'collapse' : 'expand') +
      (full ? 'Свернуть' : 'На весь экран') + '</button></div>'];
  }
  if (name === 'work-details') return ['Действия Work',
    '<ol class="step-list"><li>' + icon('check') + 'Составлена памятка по четырём этапам.</li><li>' + icon('check') + 'Пример HTML открывается без интернета.</li></ol><p class="demo-foot">Это проверяемые действия с файлом прототипа, не журнал работы модели.</p>'];
  if (name === 'schedule') return ['Утренний прогноз',forecastDemo() + '<p>Пример будущего действия: показать погоду завтра в 07:00. В этом макете уведомления не отправляются.</p>' + row('clock',scheduled?'Отключить пример':'Включить пример','schedule-toggle')];
  if (name === 'answer') return ['Действия с ответом',row('copy','Скопировать ответ','copy') +
    (mode==='work'?row('check','Действия Work','panel-work-details'): '') +
    row('files','Файлы диалога','panel-files')];
  if (name === 'settings') {
    const choices = (group,items,chosen) => items.map(([value,label]) =>
      '<label class="choice-row"><input type="radio" name="' + group + '" value="' + value + '"' +
      (value === chosen ? ' checked' : '') + '><span>' + label + '</span></label>').join('');
    return ['Настройки','<p class="list-title">Оформление</p>' +
      choices('theme',[['light','Светлое'],['dark','Тёмное'],['system','Как в системе']],settings.theme) +
      '<p class="list-title">Текст ответов</p>' +
      choices('size',[['normal','Обычный'],['large','Крупный']],settings.size) +
      '<p class="demo-foot">Настройки действуют только в этом браузере.</p>'];
  }
  return null;
}
function showPanel(name) {
  const content = contentFor(name);
  if (!content) return;
  panel = name;
  sheet.dataset.edge = ['history','project','settings'].includes(name) ? 'left' : name === 'files' ? 'right' : name === 'artifact-full' ? 'full' : 'bottom';
  $('sheet-title').textContent = content[0];
  $('sheet-content').innerHTML = content[1];
  if (!sheet.open) {
    if (supportsDialog && sheet.showModal) sheet.showModal();
    else sheet.setAttribute('open','');
  }
  if (name === 'history') $('history-search')?.addEventListener('input', e => {
    const q = e.currentTarget.value.toLocaleLowerCase('ru').trim();
    let matches=0;
    for (const row of sheet.querySelectorAll('[data-history-row]')) {
      row.hidden = !q || row.textContent.toLocaleLowerCase('ru').includes(q) ? false : true;
      if (!row.hidden) matches++;
    }
    $('empty-history').hidden=matches>0;
  });
}
function closeSheet() {
  if (sheet.open) {
    if (supportsDialog && sheet.close) sheet.close();
    else sheet.removeAttribute('open');
  }
  panel = '';
}
sheet.addEventListener('close', () => {if (!sheet.open) {panel='';$('sheet-content').replaceChildren();}});
sheet.addEventListener('click', e => {
  if (e.target !== sheet) return;
  const r = sheet.getBoundingClientRect();
  if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) closeSheet();
});
sheet.addEventListener('change', e => {
  const group = e.target.name;
  if (group !== 'theme' && group !== 'size') return;
  settings[group]=e.target.value;
  try {localStorage.setItem('spark-demo-'+group,e.target.value);} catch (_) {}
  applySettings();
});
$('preview-theme').addEventListener('click',() => {
  settings.theme=document.documentElement.dataset.theme==='dark'?'light':'dark';
  try {localStorage.setItem('spark-demo-theme',settings.theme);} catch (_) {}
  applySettings();
});
async function copySample() {
  const value = Array.from(inner.querySelectorAll('.answer:first-of-type > :is(h1,h2,p)'), element => element.innerText).join('\n\n');
  if (!value) return;
  try {
    await navigator.clipboard.writeText(value);
    closeSheet(); notice('Ответ скопирован');
  } catch (_) {
    closeSheet(); notice('Буфер обмена недоступен. Выделите текст ответа.');
  }
}
document.addEventListener('click',e => {
  const button = e.target.closest('button');
  if (!button || button.disabled) return;
  if (button.dataset.destination) {
    const destinations = {chat:lastChat,work:lastWork,agent:'agent'};
    switchTo(destinations[button.dataset.destination]); return;
  }
  if (button.dataset.panel) {showPanel(button.dataset.panel);return;}
  const action=button.dataset.action;
  if (!action) return;
  if (action.startsWith('panel-')) {showPanel(action.slice(6));return;}
  switch(action) {
    case 'open-chat':switchTo(button.dataset.id);break;
    case 'close':closeSheet();break;
    case 'new':newThread();break;
    case 'attach':closeSheet();$('pick-file').click();break;
    case 'remove-file':active().files.splice(Number(button.dataset.index),1);renderDock();break;
    case 'web':
      active().web = !active().web; renderDock();
      if (panel === 'tools') closeSheet();
      break;
    case 'suggest':active().draft=button.dataset.value;syncDraft();draft.focus();break;
    case 'copy':copySample();break;
    case 'timer-toggle':
      if (timer.deadline) {timer.ms=Math.max(0,timer.deadline-Date.now());timer.deadline=0;timer.state=timer.ms?'paused':'finished';updateTimer();}
      else startTimer();
      break;
    case 'timer-cancel':cancelTimer();break;
    case 'schedule-toggle':scheduled=!scheduled;syncSchedule();showPanel('schedule');break;
  }
});
let swipeStart = null;
document.addEventListener('touchstart', event => {
  swipeStart = null;
  if (event.touches.length !== 1 || event.target.closest('input,textarea,iframe,[contenteditable]')) return;
  const touch = event.changedTouches[0];
  const bounds = $('app').getBoundingClientRect();
  if (sheet.open) {
    if (!['left','right'].includes(sheet.dataset.edge) || !sheet.contains(event.target)) return;
    swipeStart = {x:touch.clientX,y:touch.clientY,edge:sheet.dataset.edge,close:true,time:performance.now()};
  } else if ($('app').contains(event.target) && touch.clientY >= bounds.top + 52 && touch.clientY <= bounds.bottom - 123) {
    const left = touch.clientX - bounds.left, right = bounds.right - touch.clientX;
    const edge = left <= 34 ? 'left' : right <= 34 ? 'right' : '';
    if (edge) swipeStart = {x:touch.clientX,y:touch.clientY,edge,close:false,time:performance.now()};
  }
}, {passive:true});
document.addEventListener('touchcancel', () => { swipeStart = null; });
document.addEventListener('touchend', event => {
  const start = swipeStart;
  swipeStart = null;
  if (!start || event.changedTouches.length !== 1 || performance.now() - start.time > 720) return;
  const touch = event.changedTouches[0], dx = touch.clientX - start.x, dy = Math.abs(touch.clientY - start.y);
  if (Math.abs(dx) < 52 || Math.abs(dx) < dy * 1.45) return;
  const towardRight = dx > 0;
  if (start.close) {
    if (towardRight === (start.edge === 'right')) closeSheet();
  } else if (towardRight === (start.edge === 'left')) {
    showPanel(start.edge === 'left' ? 'history' : 'files');
  }
}, {passive:true});
setCurrentState();
renderThread();
renderDock();
