(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  const view = $('content');
  const dialog = $('details');
  const details = $('detail-content');
  const native = location.hostname === 'appassets.androidplatform.net';
  const zone = 'Europe/Warsaw';
  const isoFormatter = new Intl.DateTimeFormat('sv-SE', { timeZone:zone, year:'numeric', month:'2-digit', day:'2-digit' });
  const dateFormatter = new Intl.DateTimeFormat('pl-PL', { timeZone:'UTC', day:'numeric', month:'long' });
  const longDateFormatter = new Intl.DateTimeFormat('pl-PL', { timeZone:'UTC', weekday:'long', day:'numeric', month:'long' });
  const today = isoFormatter.format(new Date());
  const isoDate = value => new Date(value + 'T12:00:00Z');
  const day = (value, n) => {
    const date = isoDate(value);
    date.setUTCDate(date.getUTCDate() + n);
    return date.toISOString().slice(0, 10);
  };
  const mondayOf = date => day(date, -((isoDate(date).getUTCDay() + 6) % 7));
  const formatted = (value, f = dateFormatter) => value && Number.isFinite(isoDate(value).getTime()) ? f.format(isoDate(value)) : '';
  const nowTime = () => new Intl.DateTimeFormat('pl-PL', { timeZone:zone, hour:'2-digit', minute:'2-digit', hourCycle:'h23' }).format(new Date());
  const upperFirst = text => text.charAt(0).toLocaleUpperCase('pl') + text.slice(1);
  const emptyText = { login:'Sesja Librusa wygasła. Zaloguj się ponownie.', network:'Nie udało się pobrać danych. Sprawdź połączenie i spróbuj ponownie.', unavailable:'Ta sekcja jest niedostępna dla Twojego dziennika.' };

  let connected = false, offlineEnabled = false, fromDisk = false, data = null, busy = false, failure = '';
  let demo = true, tab = 'today', selected = today, week = mondayOf(today), planMode = 'day', weekTarget = '', weekError = '';
  let gradeMode = 'recent', gradeQuery = '', eventMode = 'all', futureOnly = true, mailbox = 'inbox', unreadOnly = false, mailQuery = '';
  const folders = [['inbox','Wiadomości'],['pinned','Przypięte'],['notices','Ogłoszenia'],['outbox','Wysłane'],
    ['archive/inbox','Archiwum odebranych'],['archive/outbox','Archiwum wysłanych'],['notes','Uwagi'],
    ['alerts','Alerty'],['substitutions','Zastępstwa'],['absences','Nieobecności'],['justifications','Usprawiedliwienia'],['trash','Kosz']];
  let mailPageNumber = 1, mailResult = null, mailRequest = null;
  const modules = [
    ['topics','Zrealizowane lekcje','Tematy przeprowadzonych zajęć'],
    ['planned','Zaplanowane lekcje','Tematy nadchodzących zajęć'],
    ['excuses','e-Usprawiedliwienia','Statusy i daty złożonych usprawiedliwień'],
    ['files','Dokumenty szkoły','Pliki udostępnione przez szkołę'],
    ['trips','Wycieczki','Terminy i trasy wyjazdów'],
    ['days','Dni wolne','Dni wolne w kalendarzu szkoły'],
    ['conferences','Zebrania','Terminy spotkań z rodzicami'],
    ['library','Biblioteka','Książki i podręczniki wypożyczone uczniowi'],
    ['points','Oceny punktowe','Punkty i maksymalne wyniki'],
    ['descriptive','Oceny opisowe','Wyniki i oceniane umiejętności'],
    ['behaviour','Oceny zachowania','Oceny i punkty z zachowania'],
  ];
  let moduleKind = 'topics', moduleQuery = '';
  const moduleResults = new Map(), moduleRequests = new Map();
  let gradeSemester = '', lastAttemptAt = 0;
  let modalVersion = 0, toastTimer, revision = 0;
  let completed = new Set();
  let personal = [], goals = {}, pinned = new Set();
  let profileSlot = 'default', profiles = null;
  let timelineFilter = 'all', termWeek = '', attendancePeriod = 'all', attendanceSubject = '';
  let averageSubject = '';
  let deskOffset = 0;

  function node(tag, text = '', className = '') {
    const el = document.createElement(tag);
    if (text) el.textContent = text;
    if (className) el.className = className;
    return el;
  }

  function button(label, click, css = 'secondary') {
    const b = node('button', label, css);
    b.type = 'button';
    b.addEventListener('click', click);
    return b;
  }

  function link(text, path, css = 'primary') {
    const a = node('a', text, css);
    a.href = path;
    if (!native) a.addEventListener('click', e => {
      e.preventDefault();
      toast('Logowanie jest dostępne w aplikacji na Androida.');
    });
    return a;
  }

  function text(value) { return typeof value === 'string' ? value : ''; }
  function rows(name) { return Array.isArray(data?.[name]) ? data[name] : []; }
  function join(values, separator = ' · ') { return values.filter(Boolean).join(separator); }
  function hasDay(date) { return Object.prototype.hasOwnProperty.call(data?.lessons || {}, date); }

  function taskStorage() {
    if (!connected) return 'demo:done';
    return 'school:done:' + (profileSlot === 'default' ? '' : profileSlot + ':') + text(data?.student?.id);
  }

  const eventProfile = () => connected ? profileSlot + ':' + text(data?.student?.id) : '';

  function loadTasks() {
    try {
      const saved = JSON.parse(localStorage.getItem(taskStorage()) || '[]');
      completed = new Set(Array.isArray(saved) ? saved.filter(id => typeof id === 'string') : []);
    } catch { completed = new Set(); }
    personal = stored('events', []);
    goals = stored('goals', {});
    pinned = new Set(stored('pins', []));
  }

  function saveTasks() {
    try { localStorage.setItem(taskStorage(), JSON.stringify([...completed])); } catch { /* optional */ }
  }

  function stored(key, fallback, scoped = true) {
    try { return JSON.parse(localStorage.getItem(scoped ? taskStorage() + ':' + key : key)) ?? fallback; }
    catch { return fallback; }
  }

  function store(key, value, scoped = true) {
    try { localStorage.setItem(scoped ? taskStorage() + ':' + key : key, JSON.stringify(value)); return true; }
    catch { toast('Nie udało się zapisać ustawienia.'); return false; }
  }

  function selectField(title, options, current, change, parent = view) {
    const label = node('label', '', 'field');
    const control = node('select');
    for (const [value, name] of options) {
      const option = node('option', name);
      option.value = value;
      control.append(option);
    }
    control.value = current;
    control.addEventListener('change', () => change(control.value));
    label.append(node('span', title), control);
    parent.append(label);
  }

  function toast(message) {
    clearTimeout(toastTimer);
    $('toast').textContent = message;
    $('toast').hidden = false;
    toastTimer = setTimeout(() => { $('toast').hidden = true; }, 3300);
  }

  function open(title) {
    const version = ++modalVersion;
    $('detail-title').textContent = title;
    details.replaceChildren();
    if (!dialog.open) dialog.showModal();
    return version;
  }
  function line(value) { if (value) details.append(node('p', value, 'detail-line')); }
  function body(value) {
    if (!value) return;
    const p = node('p', '', 'preline');
    const urlPattern = /https?:\/\/[^\s<>()]+/g;
    let last = 0, match;
    while ((match = urlPattern.exec(value)) !== null) {
      let href = match[0];
      while (/[.,;:!?)]$/.test(href) && (!href.endsWith(')') || href.split('(').length <= href.split(')').length)) {
        href = href.slice(0, -1);
      }
      if (match.index > last) p.append(document.createTextNode(value.slice(last, match.index)));
      const a = document.createElement('a');
      a.href = '/action/external?url=' + encodeURIComponent(href);
      a.textContent = href;
      p.append(a);
      last = match.index + href.length;
      urlPattern.lastIndex = last;
    }
    if (last < value.length) p.append(document.createTextNode(value.slice(last)));
    details.append(p);
  }
  $('close-dialog').addEventListener('click', () => dialog.close());
  dialog.addEventListener('close', () => { modalVersion++; });

  function page(title, subtitle, badge, warm = false) {
    const header = node('div', '', 'page-title');
    header.append(node('h1', title));
    if (badge) header.append(node('span', badge, warm ? 'badge warm' : 'badge'));
    if (subtitle) header.append(node('p', subtitle, 'page-sub'));
    view.append(header);
  }

  function section(title, action, sub = false) {
    const bar = node('div', '', 'section-title');
    bar.append(node(sub ? 'h3' : 'h2', title));
    if (action) bar.append(action);
    view.append(bar);
  }

  function tile(value, label, act) {
    const elm = button('', act, 'tile');
    elm.append(node('strong', String(value)), node('small', label));
    return elm;
  }

  function entry({title, meta, badge, tag, warm, kind, unread, action}) {
    const item = action ? button('', action, 'item') : node('div', '', 'item');
    if (badge) item.append(node('span', badge, join(['marker', kind, warm && 'warm'], ' ')));
    const copy = node('span', '', 'item-copy');
    copy.append(node('strong', title || 'Bez tytułu'));
    if (meta) copy.append(node('span', meta));
    item.append(copy);
    if (tag) item.append(node('span', tag, warm ? 'badge warm' : 'badge'));
    if (unread) {
      const dot = node('span', '', 'unread');
      dot.setAttribute('aria-label', 'Nieprzeczytana');
      item.append(dot);
    }
    if (action && !tag) item.append(node('span', '›', 'chevron'));
    return item;
  }

  function stack(items, fallback, parent = view) {
    if (!items.length) {
      if (fallback) parent.append(node('p', fallback, 'empty'));
      return;
    }
    const group = node('div', '', 'stack');
    group.append(...items);
    parent.append(group);
  }

  function health(key) {
    const state = data?.health?.[key];
    const notice = { unavailable:'Szkoła lub Librus nie udostępnia tej sekcji.', error:'Tej sekcji nie udało się odświeżyć.',
      stale:'Wyświetlane są ostatnio dostępne dane tej sekcji.' }[state];
    if (notice) view.append(node('p', notice, 'notice'));
    else if (fromDisk && ['mail','notices','notes'].includes(key)) view.append(node('p', 'Ta sekcja wymaga połączenia z Librusem.', 'notice'));
  }

  function globalStatus() {
    if (!connected) return;
    if (busy) {
      const p = node('p', 'Odświeżam dziennik…', 'notice');
      p.setAttribute('role', 'status');
      view.append(p);
    } else if (failure) {
      const wrap = node('div', '', 'notice');
      wrap.append(node('p', emptyText[failure] || emptyText.network));
      if (failure === 'login') wrap.append(link('Połącz ponownie', '/action/login', 'text-button'));
      if (data?.syncedAt) wrap.append(node('p', 'Ostatnia aktualizacja ' + syncDate(), 'block-note'));
      view.append(wrap);
    } else if (fromDisk && data?.syncedAt) {
      view.append(node('p', 'Podgląd offline · ' + syncDate(), 'notice'));
    }
  }

  function syncDate() {
    return new Intl.DateTimeFormat('pl-PL', { timeZone:zone, day:'numeric', month:'short', hour:'2-digit', minute:'2-digit' })
      .format(new Date(data.syncedAt));
  }

  function setTab(next) {
    if (dialog.open) dialog.close();
    tab = next;
    view.scrollTop = 0;
    render();
  }

  function lessonItem(lesson, date, index) {
    const status = lesson.status === 'changed' ? 'Zastępstwo' : lesson.status === 'canceled' ? 'Odwołana' : '';
    return entry({ title:lesson.name, meta:join([lesson.to && 'do ' + lesson.to, lesson.room && 'sala ' + lesson.room, lesson.teacher]),
      badge:lesson.from || lesson.period || '—', kind:'time', warm:!!status, tag:status,
      action:() => {
        open(lesson.name);
        line(join([formatted(date, longDateFormatter), join([lesson.from, lesson.to], '–')]));
        line(join([lesson.room && 'Sala ' + lesson.room, lesson.teacher]));
        if (status) details.append(node('p', status, 'notice'));
        body(lesson.note);
        if (connected) {
          if (lesson.status !== 'canceled' && date >= today && Number.isInteger(index)) {
            details.append(link('Przypomnienie', '/action/reminder?id=l-' + date + '-' + index, 'secondary'));
          }
          details.append(portalLink('Materiały do lekcji w Synergii'));
        }
      } });
  }

  function todayPage() {
    page('Dziś w szkole', upperFirst(formatted(today, longDateFormatter)), !connected && demo ? 'Dane przykładowe' : fromDisk ? 'Offline' : '',
      !connected);
    globalStatus();
    if (!data) {
      if (!connected) {
        view.append(node('p', 'Połącz konto Synergia, aby zobaczyć swój dziennik.', 'empty'),
          link('Połącz z Librusem', '/action/login'), button('Zobacz przykład', () => {
            demo = true; data = window.schoolDemo(today); loadTasks(); render();
          }, 'text-button'));
      } else if (!busy && !failure) view.append(button('Pobierz dziennik', refresh, 'primary'));
      return;
    }

    let next = null;
    for (const date of Object.keys(data.lessons || {}).sort()) {
      if (date < today) continue;
      const lesson = (data.lessons[date] || []).find(row => row.status !== 'canceled' && (date > today || !row.from || row.from >= nowTime()));
      if (lesson) { next = {...lesson, date}; break; }
    }
    const hero = node('section', '', 'hero');
    hero.append(node('div', next ? 'Następna lekcja' : 'Plan lekcji', 'hero-kicker'));
    hero.append(node('h2', next ? next.name : 'Brak kolejnych zajęć w planie'));
    hero.append(node('p', next ? join([next.date === today ? 'Dziś' : formatted(next.date, longDateFormatter),
      join([next.from, next.to], '–'), next.room && 'sala ' + next.room]) : 'Możesz sprawdzić plan innego dnia.'));
    const b = node('div', '', 'hero-bottom');
    b.append(button('Zobacz plan', () => {
      selected = next?.date || today; week = mondayOf(selected); setTab('plan');
    }, 'primary'));
    if (data.lucky?.date === today && data.lucky?.number) b.append(node('small', 'Szczęśliwy nr ' + data.lucky.number));
    hero.append(b);
    view.append(hero);

    const upcoming = allEvents().filter(row => row.date >= today && !completed.has(row.id));
    const tiles = node('div', '', 'tiles');
    tiles.append(tile(Array.isArray(data.grades) ? rows('grades').filter(row => row.date >= day(today, -6)).length : '—', 'Oceny z 7 dni', () => {
      gradeMode = 'recent'; setTab('grades');
    }), tile(Array.isArray(data.events) || Array.isArray(data.homework) ? upcoming.filter(row => row.date <= day(today, 6)).length : '—',
      'Terminy na 7 dni', () => { eventMode = 'all'; futureOnly = true; setTab('events'); }),
    tile(Array.isArray(data.mail) ? rows('mail').filter(row => row.unread).length : '—', 'Nowe wiadomości', () => {
      mailbox = 'inbox'; unreadOnly = true; setTab('mail');
    }));
    view.append(tiles);
    section('Biurko');
    view.append(toggleGroup([['0','Dziś'],['1','Jutro']], String(deskOffset), value => { deskOffset = Number(value); render(); }, 'Dzień na biurku'));
    const deskDay = day(today, deskOffset);
    const lessons = data.lessons?.[deskDay] || [];
    stack(lessons.map((lesson,index) => lessonItem(lesson,deskDay,index)), hasDay(deskDay) ? 'Brak lekcji.' : 'Brak dostępnego planu na ten dzień.');
    stack(allEvents().filter(item => item.date === deskDay).map(eventItem), '');
    section('Najbliższe terminy', button('Wszystkie ›', () => { eventMode = 'all'; setTab('events'); }, 'text-button'));
    if (!upcoming.length) health('events');
    stack(upcoming.slice(0, 3).map(eventItem), 'Brak nadchodzących terminów w dostępnych danych.');
    section('Ostatnie oceny');
    if (!rows('grades').length) health('grades');
    stack(sortedGrades().slice(0, 3).map(gradeItem), 'Brak ocen do wyświetlenia.');
    if (!connected) view.append(link('Połącz z Librusem', '/action/login'));
  }

  function toggleGroup(options, current, choose, label) {
    const group = node('div', '', 'filters');
    group.setAttribute('role', 'group');
    group.setAttribute('aria-label', label);
    for (const [id, title] of options) {
      const control = button(title, () => choose(id), '');
      control.setAttribute('aria-pressed', String(id === current));
      group.append(control);
    }
    return group;
  }

  function planPage() {
    page('Plan lekcji', 'Zajęcia, sale i zastępstwa');
    globalStatus();
    if (!data) { view.append(node('p', 'Najpierw pobierz dziennik.', 'empty')); return; }
    const bar = node('div', '', 'toolbar');
    const prev = button('‹', () => moveWeek(-1), 'icon-button');
    prev.setAttribute('aria-label','Poprzedni tydzień');
    const next = button('›', () => moveWeek(1), 'icon-button');
    next.setAttribute('aria-label','Następny tydzień');
    bar.append(prev, node('span', join([formatted(week), formatted(day(week,6))], ' – '), 'week-name'), next);
    view.append(bar, toggleGroup([['day','Dzień'],['week','Tydzień']], planMode, mode => { planMode = mode; render(); }, 'Widok planu'));
    if (planMode === 'day') {
      const row = node('div', '', 'daybar');
      ['Pn','Wt','Śr','Cz','Pt','So','Nd'].forEach((label, i) => {
        const date = day(week,i);
        const control = button('', () => { selected = date; render(); }, 'day');
        control.append(node('span',label), node('strong',String(isoDate(date).getUTCDate())));
        control.setAttribute('aria-label', formatted(date,longDateFormatter));
        control.setAttribute('aria-pressed', String(date === selected));
        row.append(control);
      });
      view.append(row);
    }
    if (weekTarget === week) view.append(node('p','Pobieram plan tygodnia…','notice'));
    else if (weekError) view.append(node('p',emptyText[weekError] || emptyText.network,'notice'));
    else if (!hasDay(week)) health('lessons');

    const dates = planMode === 'day' ? [selected] : [...Array(7)].map((_,i) => day(week,i));
    for (const date of dates) {
      const classes = data.lessons?.[date] || [];
      if (planMode === 'week' && !classes.length && date !== today && isoDate(date).getUTCDay() % 6 === 0) continue;
      section(upperFirst(formatted(date, longDateFormatter)), null, planMode === 'week');
      stack(classes.map((lesson,index) => lessonItem(lesson,date,index)), hasDay(date) ? 'Brak lekcji.' : 'Plan jeszcze niedostępny.');
    }
    if (week !== mondayOf(today)) view.append(button('Wróć do bieżącego tygodnia', () => {
      week = mondayOf(today); selected = today; weekError = ''; render(); maybeWeek();
    }, 'text-button'));
  }

  function moveWeek(direction) {
    week = day(week, 7 * direction);
    selected = day(selected, 7 * direction);
    weekError = '';
    render();
    maybeWeek();
  }

  async function maybeWeek() {
    if (!connected || !data || hasDay(week) || weekTarget === week) return;
    const target = week, expected = revision, prior = data.student?.id;
    weekTarget = target; render();
    try {
      const result = await call('/api/week?start=' + encodeURIComponent(target));
      if (expected !== revision || data.student?.id !== prior) return;
      data.lessons = {...data.lessons,...result.days};
      offlineEnabled = result.offlineEnabled;
    } catch (error) {
      if (expected === revision && target === week) weekError = error.message;
    } finally {
      if (weekTarget === target) weekTarget = '';
      if (tab === 'plan') render();
    }
  }

  const sortedGrades = () => [...rows('grades')].sort((a,b) => text(b.date).localeCompare(text(a.date)));
  function gradeItem(grade) {
    const subject = grade.subject || 'Przedmiot';
    return entry({ title:subject, meta:join([grade.category, formatted(grade.date), grade.weight && 'waga ' + grade.weight]), badge:grade.value,
      kind:'grade', warm:grade.value === '1' || grade.value === '2', tag:grade.type,
      action:() => {
        open(subject + ' · ' + grade.value);
        line(join([grade.category, formatted(grade.date)]));
        line(join([grade.teacher, grade.weight && 'Waga ' + grade.weight, grade.semester && 'Semestr ' + grade.semester]));
        if (grade.type) line(grade.type);
        body(grade.comment);
      } });
  }

  const metric = new Intl.NumberFormat('pl-PL', { maximumFractionDigits:2 });
  const weightOf = value => value !== '' && value != null ? Number(String(value).replace(',', '.')) : NaN;
  const categoryKey = grade => 'category:' + (grade.categoryId || grade.category || 'Bez kategorii');

  function gradeNumber(grade) {
    const scale = data?.gradingSystem;
    const match = /^([0-6])([+−-])?$/.exec(text(grade.value).trim());
    if (!match) return NaN;
    const value = Number(match[1]);
    if (!value && (!scale?.zero || match[2])) return NaN;
    if (!match[2]) return value;
    if (!scale) return NaN;
    return value + (match[2] === '+' ? scale.plus : -scale.minus);
  }

  function average(grades, weights, weighted = true) {
    let total = 0, count = 0, weightSum = 0;
    for (const grade of grades) {
      if (!grade.counts) continue;
      const value = gradeNumber(grade);
      const weight = weighted ? weightOf(weights?.[categoryKey(grade)] ?? grade.weight) : 1;
      if (!Number.isFinite(value) || !Number.isFinite(weight) || weight <= 0) continue;
      total += value * weight;
      weightSum += weight;
      count++;
    }
    return {value:weightSum ? total / weightSum : NaN, count};
  }

  function estimated(grades) {
    const result = average(grades);
    return result.count ? metric.format(result.value) : '';
  }

  function overviewAverage(grades) {
    const subjects = [...new Set(grades.map(grade => grade.subject).filter(Boolean))].sort((a,b) => a.localeCompare(b,'pl'));
    selectField('Przedmiot w kalkulatorze', [['','Wszystkie przedmioty'], ...subjects.map(subject => [subject, subject])],
      subjects.includes(averageSubject) ? averageSubject : '', value => { averageSubject = value; render(); });
    const selected = grades.filter(grade => !subjects.includes(averageSubject) || averageSubject === grade.subject);
    const weights = stored('weights', {});
    const groups = new Map();
    for (const grade of selected) {
      if (grade.counts && Number.isFinite(gradeNumber(grade)) && !groups.has(categoryKey(grade))) {
        groups.set(categoryKey(grade), grade);
      }
    }
    const output = node('div', '', 'stack');
    output.setAttribute('aria-live','polite');
    view.append(output);
    function show() {
      output.replaceChildren();
      const names = subjects.includes(averageSubject) ? [averageSubject] : subjects;
      for (const name of names) {
        const list = selected.filter(grade => grade.subject === name);
        const simple = average(list, null, false);
        const weighted = average(list, weights);
        if (!simple.count && !weighted.count) continue;
        output.append(entry({title:name, meta:'Prosta ' + (simple.count ? metric.format(simple.value) : '—')
          + ' · Ważona ' + (weighted.count ? metric.format(weighted.value) : '—') + ' · ' + simple.count + ' ocen'}));
      }
      if (!output.childNodes.length) output.append(node('p','Brak ocen do obliczenia średniej.','empty'));
    }
    show();
    view.append(node('p', data?.gradingSystem ? 'Plusy i minusy są przeliczane według skali szkoły.'
      : 'W tej sesji skala szkoły jest niedostępna. Średnia obejmuje pełne oceny liczbowe.', 'block-note'));
    if (!groups.size) return;
    const form = node('form', '', 'goal-card');
    form.append(node('h2','Wagi kategorii'),node('p','Puste pole przywraca wagę z dziennika. Waga 0 pomija kategorię w średniej ważonej.'));
    for (const [key, grade] of groups) {
      const label = node('label', '', 'field');
      const input = node('input');
      input.type = 'text';
      input.inputMode = 'decimal';
      input.maxLength = 7;
      input.placeholder = Number.isFinite(weightOf(grade.weight)) ? grade.weight : 'Waga niedostępna';
      input.value = weights[key] ?? '';
      input.addEventListener('input', () => {
        const value = input.value.trim();
        if (value && !/^\d{1,4}([.,]\d{1,2})?$/.test(value)) {
          input.setCustomValidity('Wpisz nieujemną wagę, np. 1 lub 1,5.');
          input.reportValidity();
          return;
        }
        input.setCustomValidity('');
        if (value) weights[key] = value;
        else delete weights[key];
        store('weights', weights);
        show();
      });
      label.append(node('span', grade.category || 'Bez kategorii'), input);
      form.append(label);
    }
    form.addEventListener('submit', event => event.preventDefault());
    view.append(form);
  }

  function searchBox(placeholder, value, change) {
    const input = node('input', '', 'text-search');
    input.type = 'search';
    input.placeholder = placeholder;
    input.setAttribute('aria-label', placeholder);
    input.value = value;
    input.addEventListener('input', () => change(input.value));
    return input;
  }

  const lowercase = s => text(s).toLocaleLowerCase('pl');

  function attendancePage() {
    health('attendance');
    const marks = rows('attendance').filter(mark => mark.date && mark.date <= today)
      .sort((a,b) => text(b.date).localeCompare(text(a.date)));
    const semesters = [...new Set(marks.map(mark => mark.semester).filter(value => value === '1' || value === '2'))].sort();
    const periods = [['all','Wszystkie wpisy'], ...semesters.map(value => ['s'+value, 'Semestr '+value]),
      ['30','Ostatnie 30 dni'],['7','Ostatnie 7 dni']];
    if (!periods.some(([id]) => id === attendancePeriod)) attendancePeriod = 'all';
    selectField('Okres frekwencji', periods, attendancePeriod, value => { attendancePeriod = value; render(); });
    const period = marks.filter(mark => attendancePeriod === 'all' || (attendancePeriod.startsWith('s')
      ? mark.semester === attendancePeriod.slice(1) : mark.date >= day(today, 1 - Number(attendancePeriod))));
    const subjects = [...new Set(period.map(mark => mark.subject).filter(Boolean))].sort((a,b) => a.localeCompare(b,'pl'));
    if (!subjects.includes(attendanceSubject)) attendanceSubject = '';
    selectField('Przedmiot', [['','Wszystkie przedmioty'], ...subjects.map(subject => [subject, subject])],
      attendanceSubject, value => { attendanceSubject = value; render(); });
    const selection = period.filter(mark => !attendanceSubject || mark.subject === attendanceSubject);
    const summary = list => {
      const present = list.filter(mark => mark.present === true).length;
      const absent = list.filter(mark => mark.present === false || mark.absent).length;
      const unknown = list.filter(mark => typeof mark.present !== 'boolean' && !mark.absent).length;
      return {present, absent, unknown, percentage:present && !unknown ? metric.format(present * 100 / (present + absent)) + '%' : ''};
    };
    const totals = summary(selection);
    if (selection.length) {
      section(attendanceSubject || 'Podsumowanie frekwencji');
      view.append(node('p', join([totals.percentage && 'Frekwencja ' + totals.percentage,
        'Obecności ' + totals.present,'Nieobecności ' + totals.absent, totals.unknown && 'Bez klasyfikacji ' + totals.unknown]), 'notice'));
      if (!totals.percentage) view.append(node('p','Brakuje zarejestrowanych obecności lub typów wpisów. Procent jest niedostępny.', 'block-note'));
    }
    if (!attendanceSubject && subjects.length) {
      section('Frekwencja według przedmiotu');
      const groups = new Map(subjects.map(subject => [subject, []]));
      for (const mark of period) groups.get(mark.subject)?.push(mark);
      stack(subjects.map(title => {
        const result = summary(groups.get(title));
        return entry({title, meta:'Obecności ' + result.present + ' · Nieobecności ' + result.absent,
          tag:result.percentage || 'Brak %', action:() => { attendanceSubject = title; render(); }});
      }), '');
    }
    if (selection.length) view.append(node('p','Procent dotyczy zapisanych wpisów. Typy obecności i nieobecności pochodzą z ustawień szkoły.', 'block-note'));
    if (connected || demo) view.append(button('Statusy e-Usprawiedliwień', () => showModule('excuses')));
    section('Nieobecności i inne wpisy');
    stack(selection.filter(mark => !mark.ordinary).map(mark => entry({
      title:mark.label, meta:join([mark.subject, formatted(mark.date), mark.period && 'lekcja ' + mark.period]),
      badge:mark.absent ? '–' : '◷', warm:mark.absent
    })), 'Brak nieobecności lub innych wpisów w tym okresie.');
  }

  function gradesPage() {
    page('Oceny', 'Wyniki i frekwencja');
    globalStatus();
    view.append(toggleGroup([['recent','Ostatnie'],['subjects','Przedmioty'],['average','Średnie'],['attendance','Frekwencja'],['notes','Uwagi']], gradeMode,
      mode => { gradeMode = mode; render(); }, 'Sekcje ocen'));
    if (gradeMode === 'attendance') {
      attendancePage();
      return;
    }
    if (gradeMode === 'notes') {
      health('notes');
      const notes = [...rows('notes')].sort((a,b) => text(b.date).localeCompare(text(a.date)));
      stack(notes.map(note => entry({title:note.title, meta:join([note.teacher, formatted(note.date)]),
        badge:note.sentiment === 'positive' ? '+' : note.sentiment === 'negative' ? '−' : '•',
        warm:note.sentiment === 'negative', action:() => {
          open(note.title);
          line(join([note.teacher, formatted(note.date)]));
          body(note.description || 'Brak dodatkowego opisu.');
        }})), 'Brak uwag w dostępnych danych.');
      return;
    }
    health('grades');
    const semesters = [...new Set(rows('grades').map(g => text(g.semester)).filter(value => value === '1' || value === '2'))].sort();
    if (semesters.length > 1) view.append(toggleGroup([['','Cały rok'], ...semesters.map(value => [value, 'Semestr ' + value])],
      gradeSemester, value => { gradeSemester = value; render(); }, 'Semestr'));
    const relevant = sortedGrades().filter(g => !gradeSemester || semesters.length < 2 || gradeSemester === g.semester);
    if (gradeMode === 'average') { overviewAverage(relevant); return; }
    const output = node('div');
    const produce = () => {
      output.replaceChildren();
      const match = relevant.filter(g => lowercase(join([g.subject,g.category,g.value])).includes(lowercase(gradeQuery).trim()));
      if (gradeMode === 'recent' || !match.length) {
        stack(match.map(gradeItem), 'Brak pasujących ocen.', output);
        return;
      }
      const groups = new Map();
      for (const g of match) {
        const title = g.subject || 'Pozostałe';
        if (!groups.has(title)) groups.set(title, []);
        groups.get(title).push(g);
      }
      for (const [title, grades] of [...groups].sort((a,b) => a[0].localeCompare(b[0], 'pl'))) {
        const bar = node('div', '', 'section-title');
        bar.append(node('h3', title));
        const mean = estimated(grades);
        if (mean) bar.append(node('span', 'Śr. ' + mean, 'badge'));
        output.append(bar);
        stack(grades.map(gradeItem), '', output);
      }
      if (match.some(g => g.counts)) output.append(node('p','Średnia jest orientacyjna i uwzględnia dostępne wagi.', 'block-note'));
    };
    view.append(searchBox('Szukaj przedmiotu lub oceny', gradeQuery, value => { gradeQuery = value; produce(); }), output);
    produce();
  }

  const allEvents = () => [...rows('events'), ...rows('homework'), ...personal].filter(row => row.date)
    .sort((a,b) => (a.date + text(a.time)).localeCompare(b.date + text(b.time)));
  const testEvent = row => /(sprawdzian|kartkówk|praca klasowa|test|egzamin)/i.test(join([row.kind,row.title,row.description]));
  const isHomework = row => text(row.id).startsWith('h');
  const isPersonal = row => text(row.id).startsWith('p-');
  function personalEvent(existing) {
    open(existing ? 'Edytuj wydarzenie' : 'Nowe wydarzenie');
    const form = node('form', '', 'event-form');
    const fields = {};
    for (const [key, label, type, limit] of [['title','Tytuł','text',140],['date','Data','date'],['time','Godzina','time'],['description','Opis','textarea',600]]) {
      const wrap = node('label', '', 'field');
      const input = node(type === 'textarea' ? 'textarea' : 'input');
      if (type !== 'textarea') input.type = type;
      if (limit) input.maxLength = limit;
      input.required = key === 'title' || key === 'date';
      if (key === 'date') { input.min = '1900-01-01'; input.max = '2199-12-31'; }
      input.value = existing?.[key] || (key === 'date' ? today : '');
      wrap.append(node('span', label), input);
      form.append(wrap);
      fields[key] = input;
    }
    const submit = node('button', 'Zapisz wydarzenie', 'primary');
    submit.type = 'submit';
    form.append(submit);
    form.addEventListener('submit', event => {
      event.preventDefault();
      const title = fields.title.value.trim();
      if (!title) { fields.title.focus(); return; }
      const row = {id:existing?.id || 'p-' + [...crypto.getRandomValues(new Uint8Array(12))].map(v => v.toString(16).padStart(2,'0')).join(''),
        kind:'Własne', title, date:fields.date.value, time:fields.time.value, description:fields.description.value.trim()};
      const updated = [...personal.filter(item => item.id !== row.id), row];
      if (!store('events', updated)) return;
      if (native && existing && (existing.date !== row.date || existing.time !== row.time)) cancelPersonalReminder(row.id);
      personal = updated;
      eventMode = 'own';
      termWeek = '';
      if (row.date < today) futureOnly = false;
      setTab('events');
      toast('Zapisano wydarzenie na telefonie.');
    });
    details.append(form);
  }

  function cancelPersonalReminder(id) {
    call('/api/cancel-personal?' + new URLSearchParams({id, profile:eventProfile()}))
      .catch(() => toast('Nie udało się usunąć przypomnienia.'));
  }
  function eventItem(event) {
    const done = completed.has(event.id);
    const title = event.title || event.kind || 'Termin';
    return entry({ title, meta:join([event.subject, formatted(event.date), event.time, done && 'Zrobione']),
      badge:isoDate(event.date).getUTCDate().toString(), tag:done ? '✓' : event.kind,
      warm:testEvent(event), action:() => {
        open(title);
        line(join([event.kind, event.subject, formatted(event.date, longDateFormatter), event.time]));
        if (event.description !== title) body(event.description);
        if (isHomework(event)) details.append(button(done ? 'Cofnij oznaczenie' : 'Oznacz jako zrobione', () => {
          if (done) completed.delete(event.id); else completed.add(event.id);
          saveTasks(); dialog.close(); render(); toast(done ? 'Cofnięto oznaczenie.' : 'Oznaczono w Dzwonku.');
        }, 'primary'));
        if (isPersonal(event)) {
          details.append(button('Edytuj', () => personalEvent(event)));
          details.append(button('Usuń', () => {
            open('Usunąć wydarzenie?');
            line(title);
            details.append(button('Usuń wydarzenie', () => {
              const updated = personal.filter(row => row.id !== event.id);
              if (!store('events', updated)) return;
              if (native) cancelPersonalReminder(event.id);
              personal = updated;
              dialog.close(); render();
            }, 'primary'), button('Anuluj', () => dialog.close()));
          }));
        } else if (isHomework(event) && connected) {
          if (event.submissionRequired) line('Nauczyciel wymaga przesłania rozwiązania.');
          for (const file of event.attachments || []) details.append(link('Otwórz ' + (file.name || 'załącznik'),
            '/action/homework-file?' + new URLSearchParams({id:file.id}), 'secondary'));
          details.append(portalLink('Oddaj zadanie w Synergii'));
        }
        if (connected || native && isPersonal(event)) {
          const actions = node('div', '', 'filters');
          const query = new URLSearchParams({id:event.id});
          if (isPersonal(event)) for (const [name, value] of Object.entries({title, date:event.date, time:event.time, profile:eventProfile()})) query.set(name, value);
          if (event.date >= today) actions.append(link('Przypomnienie', '/action/reminder?' + query, 'secondary'));
          actions.append(link('Dodaj do kalendarza', '/action/calendar?' + query, 'secondary'));
          actions.append(link('Zapisz plik .ics', '/action/ics?' + query, 'secondary'));
          details.append(actions);
        }
      } });
  }

  function eventsPage() {
    page('Terminy', 'Sprawdziany, wydarzenia i zadania');
    globalStatus();
    view.append(button('Dodaj wydarzenie', () => personalEvent(), 'primary'));
    view.append(toggleGroup([['all','Wszystkie'],['tests','Sprawdziany'],['homework','Zadania'],['own','Własne'],['done','Zrobione']], eventMode,
      mode => { eventMode = mode; render(); }, 'Typ terminu'));
    view.append(toggleGroup([['list','Lista'],['week','Tydzień']], termWeek ? 'week' : 'list', value => {
      termWeek = value === 'week' ? mondayOf(today) : ''; render();
    }, 'Widok terminów'));
    if (termWeek) {
      const bar = node('div', '', 'toolbar');
      bar.append(button('Poprzedni tydzień', () => { termWeek = day(termWeek,-7); render(); }),
        node('span', join([formatted(termWeek), formatted(day(termWeek,6))], ' – '), 'week-name'),
        button('Następny tydzień', () => { termWeek = day(termWeek,7); render(); }));
      view.append(bar);
    } else view.append(button(futureOnly ? 'Pokaż także minione' : 'Pokaż nadchodzące', () => { futureOnly = !futureOnly; render(); }, 'text-button'));
    if (eventMode !== 'homework') health('events');
    if (eventMode !== 'tests') health('homework');
    let list = allEvents().filter(row => (eventMode === 'all' || (eventMode === 'done' ? completed.has(row.id)
      : eventMode === 'homework' ? isHomework(row) : eventMode === 'own' ? isPersonal(row) : !isHomework(row) && !isPersonal(row) && testEvent(row)))
      && (termWeek ? row.date >= termWeek && row.date <= day(termWeek,6) : !futureOnly || eventMode === 'done' || row.date >= today));
    if (!termWeek && !futureOnly) list.reverse();
    const dates = new Map();
    for (const row of list) {
      if (!dates.has(row.date)) dates.set(row.date, []);
      dates.get(row.date).push(row);
    }
    if (!dates.size) stack([], 'Brak terminów dla tego widoku.');
    for (const [date, items] of dates) {
      section(upperFirst(formatted(date,longDateFormatter)), null, true);
      stack(items.map(eventItem), '');
    }
  }

  function mailPage() {
    page('Skrzynka', 'Wiadomości i ogłoszenia');
    globalStatus();
    view.append(toggleGroup(folders.slice(0, connected ? 4 : 3), folders.slice(0,4).some(([id]) => id === mailbox) ? mailbox : '',
      chooseMailbox, 'Skrzynka'));
    if (connected) {
      selectField('Inne foldery', [['','Wybierz folder'], ...folders.slice(4)], folders.slice(4).some(([id]) => id === mailbox) ? mailbox : '',
        value => { if (value) chooseMailbox(value); });
      view.append(link('Napisz wiadomość', '/action/compose'));
    }
    health(mailbox === 'notices' ? 'notices' : 'mail');
    const output = node('div');
    const produce = () => {
      output.replaceChildren();
      const term = lowercase(mailQuery).trim();
      const needsFetch = mailbox !== 'notices' && mailbox !== 'pinned' && connected;
      const source = needsFetch ? mailResult?.items || (mailbox === 'inbox' && mailPageNumber === 1 ? rows('mail') : [])
        : rows(mailbox === 'notices' ? 'notices' : 'mail');
      const list = source
        .filter(item => (!unreadOnly || item.unread) && (mailbox !== 'pinned' || pinned.has(item.id))
          && lowercase(join([item.title,item.sender, item.preview, item.description])).includes(term));
      if (needsFetch && !mailResult && !list.length) {
        output.append(node('p','Wczytuję folder…','notice'));
        return;
      }
      if (needsFetch && mailResult?.error) output.append(node('p',emptyText[mailResult.error] || emptyText.network,'notice'));
      if (mailbox !== 'notices') stack(list.sort((a,b) => Number(mailbox === 'inbox' && pinned.has(b.id)) - Number(mailbox === 'inbox' && pinned.has(a.id)))
        .map(item => entry({title:item.title, meta:join([item.sender,formatted(item.date)]),
          badge:'✉', tag:pinned.has(item.id) ? 'Przypięta' : '', unread:item.unread, action:() => openMail(item)})),
        'Brak pasujących wiadomości.', output);
      else stack(list.map(noticeItem), 'Brak pasujących ogłoszeń.', output);
    };
    if (mailbox === 'inbox') view.append(button(unreadOnly ? 'Pokaż wszystkie' : 'Tylko nieprzeczytane',
      () => { unreadOnly = !unreadOnly; render(); }, 'text-button'));
    view.append(searchBox('Szukaj w skrzynce', mailQuery, value => { mailQuery = value; produce(); }), output);
    produce();
    if (connected && mailbox !== 'notices') {
      if (mailbox !== 'pinned') {
        const pages = node('div', '', 'filters');
        if (mailPageNumber > 1) pages.append(button('Poprzednia strona', () => { mailPageNumber--; mailResult = null; render(); }));
        if (mailResult?.more && mailPageNumber < 500) pages.append(button('Następna strona', () => { mailPageNumber++; mailResult = null; render(); }));
        view.append(pages);
        if (!mailResult) loadMailbox();
        else if (mailResult.error) view.append(button('Spróbuj ponownie', () => { mailResult = null; render(); }));
      }
      view.append(link('Otwórz skrzynkę Librusa', '/action/messages', 'text-button'));
    }
  }

  function chooseMailbox(value) {
    mailbox = value; unreadOnly = false; mailQuery = ''; mailPageNumber = 1; mailResult = null; render();
  }

  async function loadMailbox() {
    const folder = mailbox, page = mailPageNumber, expected = revision, slot = profileSlot;
    const key = [expected,slot,folder,page].join(':');
    if (mailRequest === key) return;
    mailRequest = key;
    let result;
    try { result = await call('/api/mailbox?' + new URLSearchParams({folder,page})); }
    catch (error) { result = {error:error.message}; }
    if (mailRequest !== key) return;
    mailRequest = null;
    if (revision !== expected || profileSlot !== slot || mailbox !== folder || mailPageNumber !== page) return;
    mailResult = result;
    if (tab === 'mail') render();
  }

  async function openMail(item) {
    const folder = item.folder || 'inbox';
    const version = open(item.title || 'Wiadomość');
    line(join([item.sender, formatted(item.date)]));
    const pin = button(pinned.has(item.id) ? 'Odepnij wiadomość' : 'Przypnij wiadomość', () => {
      const next = new Set(pinned);
      if (next.has(item.id)) next.delete(item.id); else next.add(item.id);
      if (!store('pins', [...next])) return;
      pinned = next;
      pin.textContent = pinned.has(item.id) ? 'Odepnij wiadomość' : 'Przypnij wiadomość';
      if (tab === 'mail') render();
    });
    if (folder === 'inbox') details.append(pin);
    if (connected) details.append(link('Pełna skrzynka i odpowiedzi', '/action/messages', 'secondary'), contentReminder('mail', item.id));
    if (!connected) {
      item.unread = false;
      body(item.body || item.preview);
      render();
      return;
    }
    const status = node('p','Wczytuję wiadomość…','detail-line');
    details.append(status);
    try {
      const result = await call('/api/message?' + new URLSearchParams({id:item.id, folder}));
      item.unread = false;
      if (tab === 'mail') render();
      if (!dialog.open || version !== modalVersion) return;
      status.remove();
      body(result.body || item.preview || 'Pusta wiadomość.');
      if (result.reply) details.append(link('Odpowiedz w Dzwonku', '/action/reply?' +
        new URLSearchParams({id:item.id,title:item.title || '',sender:item.sender || ''}), 'primary'));
      for (const receipt of result.receipts || []) line(join([receipt.name, receipt.date ? 'Odczytano ' + receipt.date : 'Nie odczytano']));
      if (result.attachments?.length) {
        line('Załączniki');
        for (const file of result.attachments) {
          if (file.id && !folder.startsWith('archive/')) details.append(fileLink(file.name, {kind:'mail',folder,id:item.id,file:file.id}));
          else line(file.name);
        }
        if (folder.startsWith('archive/')) details.append(link('Otwórz załączniki archiwum w Librusie', '/action/messages', 'secondary'));
      }
    } catch (error) {
      if (!dialog.open || version !== modalVersion) return;
      status.textContent = emptyText[error.message] || emptyText.network;
      body(item.preview);
      details.append(link('Otwórz w Librusie', '/action/messages', 'secondary'));
    }
  }

  window.onMessageSent = () => { chooseMailbox('outbox'); setTab('mail'); };

  function fileLink(name, params) {
    const label = name || 'Załącznik';
    return link('Zapisz ' + label, '/action/file?' + new URLSearchParams({...params,name:label}), 'secondary');
  }

  function portalLink(label, part = 'diary') {
    return link(label, '/action/portal?part=' + part, 'secondary');
  }

  function contentReminder(kind, id) {
    return link('Przypomnienie', '/action/content-reminder?' + new URLSearchParams({kind,id}), 'secondary');
  }

  function noticeItem(item) {
    return entry({title:item.title, meta:formatted(item.date), badge:'▤', action:() => {
      open(item.title || 'Ogłoszenie');
      line(formatted(item.date));
      body(item.description);
      if (connected) details.append(contentReminder('notice', item.id));
    }});
  }

  function timelinePage() {
    page('Oś czasu', 'Oceny, terminy i informacje ze szkoły');
    globalStatus();
    const categories = [['all','Wszystko'],['grade','Oceny'],['event','Terminy'],['mail','Wiadomości'],['school','Frekwencja i ogłoszenia']];
    view.append(toggleGroup(categories, timelineFilter, value => { timelineFilter = value; render(); }, 'Filtr osi czasu'));
    const feed = [
      ...sortedGrades().map(item => ({date:item.date, type:'grade', display:() => gradeItem(item)})),
      ...allEvents().map(item => ({date:item.date, type:'event', display:() => eventItem(item)})),
      ...rows('mail').map(item => ({date:item.date, type:'mail', display:() => entry({
        title:item.title, meta:join(['Wiadomość',item.sender]), badge:'✉', unread:item.unread, action:() => openMail(item)
      })})),
      ...rows('notices').map(item => ({date:item.date, type:'school', display:() => noticeItem(item)})),
      ...rows('notes').map(item => ({date:item.date, type:'school', display:() => entry({
        title:item.title, meta:join(['Uwaga',item.teacher]), badge:'•', action:() => { open(item.title); body(item.description); }
      })})),
      ...rows('attendance').filter(item => !item.ordinary).map(item => ({date:item.date, type:'school', display:() => entry({
        title:item.label, meta:item.subject, badge:'◷', action:() => { gradeMode = 'attendance'; setTab('grades'); }
      })})),
    ].filter(item => formatted(item.date) && (timelineFilter === 'all' || timelineFilter === item.type))
      .sort((a,b) => b.date.localeCompare(a.date));
    const output = node('div');
    view.append(output);
    function display(limit) {
      output.replaceChildren();
      const groups = new Map();
      for (const item of feed.slice(0, limit)) {
        if (!groups.has(item.date)) groups.set(item.date, []);
        groups.get(item.date).push(item.display());
      }
      for (const [date, items] of groups) {
        output.append(node('h2', upperFirst(formatted(date,longDateFormatter)), 'section-title'));
        stack(items, '', output);
      }
      if (!groups.size) stack([], 'Brak wpisów w tej części osi czasu.', output);
      if (limit < feed.length) output.append(button('Pokaż wcześniejsze wpisy', () => display(limit + 50), 'text-button'));
    }
    display(50);
  }

  function searchPage() {
    page('Szukaj w dzienniku', 'W dostępnym planie, ocenach, terminach i skrzynce');
    const output = node('div');
    const collect = [
      ['Lekcje', Object.entries(data?.lessons || {}).flatMap(([date, lessons]) => lessons.map((lesson,index) =>
        ({key:join([lesson.name,lesson.teacher,lesson.room]), display:() => lessonItem(lesson,date,index)})))],
      ['Oceny', sortedGrades().map(item => ({key:join([item.subject,item.value,item.category,item.comment]),display:() => gradeItem(item)}))],
      ['Terminy', allEvents().map(item => ({key:join([item.title,item.subject,item.kind,item.description]),display:() => eventItem(item)}))],
      ['Wiadomości', rows('mail').map(item => ({key:join([item.title,item.sender,item.preview]),display:() =>
        entry({title:item.title, meta:join([item.sender,formatted(item.date)]), badge:'✉', action:() => openMail(item)})}))],
      ['Ogłoszenia', rows('notices').map(item => ({key:join([item.title,item.description]),display:() => noticeItem(item)}))],
    ];
    const search = searchBox('Szukana fraza', '', value => {
      output.replaceChildren();
      const term = lowercase(value).trim();
      if (!term) return;
      for (const [title, items] of collect) {
        const matches = items.filter(item => lowercase(item.key).includes(term));
        if (!matches.length) continue;
        output.append(node('h2', title + ' · ' + matches.length, 'section-title'));
        stack(matches.slice(0,50).map(item => item.display()), '', output);
      }
      if (!output.childNodes.length) stack([], 'Nic nie znaleziono w pobranych danych.', output);
    });
    view.append(search, output);
  }

  function goalsPage() {
    page('Moje cele', 'Ustal docelową ocenę dla przedmiotu');
    globalStatus();
    const subjects = new Map();
    for (const grade of sortedGrades()) {
      if (!grade.subject) continue;
      if (!subjects.has(grade.subject)) subjects.set(grade.subject, []);
      subjects.get(grade.subject).push(grade);
    }
    for (const subject of Object.keys(goals)) if (!subjects.has(subject)) subjects.set(subject, []);
    const options = [['','Bez celu'], ...[1,2,3,4,5,6].map(value => [String(value),String(value)])];
    for (const [subject, grades] of [...subjects].sort(([a],[b]) => a.localeCompare(b,'pl'))) {
      const mean = estimated(grades);
      const hasGoal = Object.prototype.hasOwnProperty.call(goals, subject);
      const card = node('article', '', 'goal-card');
      card.append(node('h2', subject), node('p', mean ? 'Średnia orientacyjna · ' + mean : 'Brak średniej w dostępnych ocenach'));
      selectField('Cel z przedmiotu ' + subject, options, hasGoal ? String(goals[subject]) : '', value => {
        const updated = {...goals};
        if (value) Object.defineProperty(updated, subject, {value:Number(value), enumerable:true, configurable:true, writable:true});
        else delete updated[subject];
        if (store('goals', updated)) { goals = updated; render(); }
      }, card);
      if (mean) {
        const progress = node('progress');
        progress.max = 6;
        progress.value = Number(mean.replace(',','.'));
        progress.setAttribute('aria-label', 'Bieżąca średnia z przedmiotu ' + subject);
        card.append(progress);
        if (hasGoal) card.append(node('p',
          progress.value >= goals[subject] ? 'Średnia osiągnęła cel' : 'Cel · ' + goals[subject]));
      }
      view.append(card);
    }
    if (!subjects.size) stack([], 'Po pobraniu ocen pojawią się tutaj przedmioty.');
  }

  function applyAppearance() {
    document.documentElement.dataset.theme = stored('theme', 'system', false);
    document.documentElement.dataset.color = stored('color', 'green', false);
    $('account').textContent = stored('avatar', 'Konto') || 'Konto';
    $('account').setAttribute('aria-label', 'Konto');
  }

  const systemDark = matchMedia('(prefers-color-scheme: dark)');
  const applySystemTheme = () => { document.documentElement.dataset.systemDark = String(systemDark.matches); };
  systemDark.addEventListener('change', applySystemTheme);
  applySystemTheme();
  window.onSystemTheme = dark => { document.documentElement.dataset.systemDark = String(dark); };

  function settingsPage() {
    open('Wygląd i ustawienia');
    selectField('Tryb wyświetlania', [['system','Jak w systemie'],['light','Jasny'],['dark','Ciemny']],
      stored('theme', 'system', false), value => { if (store('theme', value, false)) applyAppearance(); }, details);
    selectField('Kolor', [['green','Zieleń'],['blue','Niebieski'],['plum','Śliwka']],
      stored('color', 'green', false), value => { if (store('color', value, false)) applyAppearance(); }, details);
    selectField('Awatar', [['Konto','Napis Konto'],['🔔','Dzwonek'],['🎒','Plecak'],['🌿','Liść'],['⭐','Gwiazda']],
      stored('avatar', 'Konto'), value => { if (store('avatar', value)) applyAppearance(); }, details);
    if (connected) {
      details.append(link('Powiadomienia o zmianach', '/action/updates', 'secondary'));
      line('Android sprawdza dziennik okresowo, w miarę dostępności internetu i baterii.');
    }
  }

  function morePage() {
    page('Więcej', '');
    stack([
      entry({title:'Oś czasu', meta:'Oceny, wiadomości i wydarzenia według daty', badge:'◷', action:() => setTab('timeline')}),
      entry({title:'Szukaj w dzienniku', badge:'⌕', action:() => setTab('search')}),
      entry({title:'Moje cele', meta:'Cele z przedmiotów i średnie', badge:'✦', action:() => setTab('goals')}),
      entry({title:'Frekwencja', meta:'Statystyki i wpisy według przedmiotu', badge:'▤', action:() => { gradeMode = 'attendance'; setTab('grades'); }}),
      entry({title:'Wygląd i ustawienia', badge:'⚙', action:settingsPage}),
      entry({title:'Konto', badge:'●', action:accountPage}),
    ], '');
    if (connected || demo) {
      section('Dziennik');
      stack(modules.map(([id,title,meta]) => entry({title,meta,action:() => showModule(id)})), '');
    }
    if (connected) {
      section('Oficjalna Synergia');
      const modules = node('div', '', 'filters');
      modules.append(portalLink('Dziennik i pozostałe moduły'), portalLink('Konto LIBRUS', 'account'),
        portalLink('Pasje i zajęcia dodatkowe w LibrusGO', 'go'),
        portalLink('Zdjęcie do e-legitymacji w aplikacji Librus', 'official'));
      view.append(modules);
    }
  }

  function showModule(kind) {
    moduleKind = kind;
    moduleQuery = '';
    if (connected) moduleResults.delete(kind);
    setTab('module');
  }

  function modulePage() {
    const [, title, hint] = modules.find(([id]) => id === moduleKind);
    page(title, hint);
    const kind = moduleKind;
    const record = connected ? moduleResults.get(kind) : {items:rows('module-' + kind)};
    const output = node('div');
    if (connected && kind === 'excuses') view.append(portalLink('Wyślij e-Usprawiedliwienie w Librusie','excuses'));
    if (connected && (kind === 'planned' || kind === 'topics')) {
      view.append(portalLink('Materiały w oficjalnej Synergii', kind));
    }
    if (!record) {
      view.append(node('p','Pobieram dane z Librusa…','notice'));
      loadModule(kind);
      return;
    }
    if (record.error) {
      view.append(node('p',emptyText[record.error] || emptyText.network,'notice'),
        button('Spróbuj ponownie', () => { moduleResults.delete(kind); render(); }));
      return;
    }
    function show(limit = 80) {
      output.replaceChildren();
      const matches = record.items.filter(item => lowercase(join([item.title,item.subject,item.description,item.date,item.badge]))
        .includes(lowercase(moduleQuery).trim())).sort((a,b) => text(b.date).localeCompare(text(a.date)));
      stack(matches.slice(0,limit).map(item => entry({
        title:item.title, meta:join([item.subject,formatted(item.date), item.end !== item.date && formatted(item.end)]), badge:item.badge,
        action:() => {
          open(item.title);
          line(join([item.subject,formatted(item.date),item.end !== item.date && formatted(item.end),item.badge]));
          body(item.description);
          if (kind === 'files' && connected && item.id) details.append(fileLink(item.title,{kind:'school',id:item.id}));
          if (connected && (kind === 'topics' || kind === 'planned')) details.append(portalLink('Otwórz materiały w Synergii', kind));
        }
      })), 'Brak wpisów w tej sekcji.', output);
      if (matches.length > limit) output.append(button('Pokaż kolejne wpisy', () => show(limit + 80), 'text-button'));
    }
    view.append(searchBox('Szukaj w tej sekcji', moduleQuery, value => { moduleQuery = value; show(); }), output);
    show();
  }

  async function loadModule(kind) {
    if (moduleRequests.has(kind)) return;
    const token = {};
    moduleRequests.set(kind, token);
    let result;
    try { result = await call('/api/module?' + new URLSearchParams({kind})); }
    catch (error) { result = {error:error.message}; }
    if (moduleRequests.get(kind) !== token) return;
    moduleRequests.delete(kind);
    moduleResults.set(kind,result);
    if (tab === 'module' && moduleKind === kind) render();
  }

  async function call(path) {
    const response = await fetch(path, { cache:'no-store' });
    if (!response.ok) throw new Error('network');
    const data = await response.json();
    if (!data.ok) throw new Error(data.error || 'network');
    return data;
  }

  function adopt(state) {
    const previousKey = taskStorage();
    const previousSlot = profileSlot;
    profileSlot = state.slot || profileSlot;
    profiles = state.profiles || profiles;
    connected = state.connected;
    offlineEnabled = state.offlineEnabled;
    fromDisk = state.fromDisk;
    data = connected ? state.data : demo ? window.schoolDemo(today) : null;
    if (previousKey !== taskStorage()) loadTasks();
    if (previousKey !== taskStorage() || previousSlot !== profileSlot) resetModules();
    applyAppearance();
    $('refresh').hidden = !connected;
  }

  function resetModules() {
    moduleResults.clear(); moduleRequests.clear();
    mailRequest = null; mailResult = null; mailPageNumber = 1;
    mailbox = 'inbox'; mailQuery = ''; unreadOnly = false;
  }

  async function refresh() {
    if (!connected || busy) return;
    const expected = revision;
    busy = true;
    lastAttemptAt = Date.now();
    failure = '';
    $('refresh').disabled = true;
    render();
    try {
      const updated = await call('/api/refresh');
      if (expected !== revision) return;
      adopt(updated);
      mailResult = null;
      weekError = '';
    } catch (error) {
      if (expected === revision) failure = error.message;
    } finally {
      if (expected === revision) {
        busy = false;
        $('refresh').disabled = false;
        render();
        if (tab === 'plan' && !failure) maybeWeek();
      }
    }
  }

  function accountPage() {
    open('Konto');
    if (profiles?.items.length > 1 || profiles?.canAdd && connected) {
      const choices = node('div', '', 'filters');
      for (const account of profiles.items) {
        if (account.id !== profileSlot) choices.append(link(account.label, '/action/profile?id=' + encodeURIComponent(account.id), 'secondary'));
      }
      if (profiles.canAdd) choices.append(link('Dodaj inne konto', '/action/add-profile', 'secondary'));
      details.append(choices);
    }
    if (!connected) {
      body('Połącz konto ucznia lub rodzica w Librus Synergia.');
      details.append(link('Połącz z Librusem', '/action/login'));
      details.append(button('Wygląd i ustawienia', settingsPage));
      details.append(button(demo ? 'Ukryj przykład' : 'Pokaż przykład', () => {
        demo = !demo;
        try { localStorage.setItem('hide-demo', String(!demo)); } catch { /* optional */ }
        data = demo ? window.schoolDemo(today) : null;
        loadTasks(); dialog.close(); setTab('today');
      }, 'text-button'));
      return;
    }
    line(data?.student?.name || 'Konto Synergia');
    if (data?.syncedAt) line('Ostatnie pobranie · ' + syncDate());
    const control = node('input');
    control.type = 'checkbox';
    control.checked = offlineEnabled;
    const label = node('label');
    label.append(control, node('span','Zachowuj na telefonie zaszyfrowany podgląd planu, ocen i terminów.'));
    details.append(label);
    details.append(button('Wygląd i ustawienia', settingsPage));
    line('Wiadomości i ogłoszenia są dostępne po połączeniu z Librusem.');
    control.addEventListener('change', async () => {
      const value = control.checked;
      control.disabled = true;
      try {
        const answer = await call('/api/offline?enabled=' + (value ? '1' : '0'));
        offlineEnabled = answer.offlineEnabled;
        toast(value ? 'Włączono podgląd offline.' : 'Usunięto podgląd offline.');
      } catch {
        control.checked = offlineEnabled;
        toast('Nie udało się zmienić ustawienia.');
      } finally { control.disabled = false; }
    });
    details.append(link('Odłącz konto', '/action/logout','secondary'));
  }

  function render() {
    view.replaceChildren();
    for (const b of $('navigation').querySelectorAll('button')) {
      if (b.dataset.tab === tab || b.dataset.tab === 'more' && ['timeline','goals','search','module'].includes(tab)) b.setAttribute('aria-current','page');
      else b.removeAttribute('aria-current');
    }
    ({today:todayPage,plan:planPage,grades:gradesPage,events:eventsPage,mail:mailPage,more:morePage,timeline:timelinePage,goals:goalsPage,search:searchPage,module:modulePage}[tab])();
  }

  $('navigation').addEventListener('click', event => {
    const target = event.target.closest('button[data-tab]');
    if (!target) return;
    setTab(target.dataset.tab);
    if (tab === 'plan') maybeWeek();
  });
  $('account').addEventListener('click', accountPage);
  $('refresh').addEventListener('click', refresh);
  window.handleAppBack = () => {
    if (dialog.open) { dialog.close(); return true; }
    if (['timeline','goals','search','module'].includes(tab)) { setTab('more'); return true; }
    if (tab !== 'today') { setTab('today'); return true; }
    return false;
  };

  window.openSchoolEvents = () => { eventMode = 'all'; setTab('events'); return true; };
  window.onDiaryResume = () => {
    if (connected && !dialog.open && Date.now() - lastAttemptAt > 10 * 60 * 1000) refresh();
  };

  window.onSchoolSignIn = async () => {
    revision++;
    resetModules();
    busy = false; failure = ''; weekError = ''; weekTarget = '';
    if (dialog.open) dialog.close();
    try { adopt(await call('/api/state')); } catch { return; }
    setTab('today');
    refresh();
  };

  window.onSchoolSignOut = async slot => {
    revision++;
    resetModules();
    try {
      for (const key of Object.keys(localStorage)) {
        if (!key.startsWith('school:done:')) continue;
        const scopedSlot = /^school:done:(konto[2-5]):/.exec(key)?.[1] || 'default';
        if (scopedSlot === slot) localStorage.removeItem(key);
      }
    } catch { /* optional */ }
    busy = false; failure = ''; weekError = ''; weekTarget = '';
    $('refresh').disabled = false;
    try { adopt(await call('/api/state')); } catch { return; }
    setTab('today');
    toast('Odłączono konto.');
    if (connected) refresh();
  };

  async function start() {
    try { demo = localStorage.getItem('hide-demo') !== 'true'; } catch { /* optional */ }
    data = demo ? window.schoolDemo(today) : null;
    if (native) {
      try { adopt(await call('/api/state')); }
      catch { failure = 'network'; }
    }
    loadTasks();
    applyAppearance();
    render();
    if (connected) refresh();
  }
  start();
})();
