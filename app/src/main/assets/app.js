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
  let gradeSemester = '', lastAttemptAt = 0;
  let modalVersion = 0, toastTimer, revision = 0;
  let completed = new Set();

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
    return connected ? 'school:done:' + text(data?.student?.id) : 'demo:done';
  }

  function loadTasks() {
    try {
      const saved = JSON.parse(localStorage.getItem(taskStorage()) || '[]');
      completed = new Set(Array.isArray(saved) ? saved.filter(id => typeof id === 'string') : []);
    } catch { completed = new Set(); }
  }

  function saveTasks() {
    try { localStorage.setItem(taskStorage(), JSON.stringify([...completed])); } catch { /* optional */ }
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
  function body(value) { if (value) details.append(node('p', value, 'preline')); }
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

  function lessonItem(lesson, date) {
    const status = lesson.status === 'changed' ? 'Zastępstwo' : lesson.status === 'canceled' ? 'Odwołana' : '';
    return entry({ title:lesson.name, meta:join([lesson.to && 'do ' + lesson.to, lesson.room && 'sala ' + lesson.room, lesson.teacher]),
      badge:lesson.from || lesson.period || '—', kind:'time', warm:!!status, tag:status,
      action:() => {
        open(lesson.name);
        line(join([formatted(date, longDateFormatter), join([lesson.from, lesson.to], '–')]));
        line(join([lesson.room && 'Sala ' + lesson.room, lesson.teacher]));
        if (status) details.append(node('p', status, 'notice'));
        body(lesson.note);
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
      stack(classes.map(lesson => lessonItem(lesson,date)), hasDay(date) ? 'Brak lekcji.' : 'Plan jeszcze niedostępny.');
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

  function estimated(grades) {
    const valid = grades.filter(g => g.counts && /^[1-6]$/.test(g.value) && Number(String(g.weight).replace(',', '.')) > 0);
    if (!valid.length) return '';
    let total = 0, weightSum = 0;
    for (const g of valid) { const w = Number(String(g.weight).replace(',', '.')); total += Number(g.value) * w; weightSum += w; }
    return new Intl.NumberFormat('pl-PL', { maximumFractionDigits:2 }).format(total / weightSum);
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
  function gradesPage() {
    page('Oceny', 'Wyniki i frekwencja');
    globalStatus();
    view.append(toggleGroup([['recent','Ostatnie'],['subjects','Przedmioty'],['attendance','Frekwencja'],['notes','Uwagi']], gradeMode,
      mode => { gradeMode = mode; render(); }, 'Sekcje ocen'));
    if (gradeMode === 'attendance') {
      health('attendance');
      const marks = [...rows('attendance')].sort((a,b) => text(b.date).localeCompare(text(a.date)));
      if (marks.length) {
        const begin = day(today, -29);
        const recent = marks.filter(mark => mark.date >= begin && mark.date <= today);
        const absences = recent.filter(mark => mark.absent).length;
        const late = recent.filter(mark => !mark.absent && lowercase(mark.label).includes('spóź')).length;
        view.append(node('p', absences + ' nieobecności · ' + late + ' spóźnień w ostatnich 30 dniach', 'notice'));
      }
      stack(marks.map(mark => entry({title:mark.label, meta:join([mark.subject, formatted(mark.date), mark.period && 'lekcja ' + mark.period]),
        badge:mark.absent ? '–' : '◷', warm:mark.absent})), 'Brak nieobecności lub innych wpisów w dostępnych danych.');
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
    const output = node('div');
    const produce = () => {
      output.replaceChildren();
      const match = sortedGrades().filter(g => (!gradeSemester || semesters.length < 2 || gradeSemester === g.semester)
        && lowercase(join([g.subject,g.category,g.value])).includes(lowercase(gradeQuery).trim()));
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
      if (match.some(g => g.counts)) output.append(node('p','Średnia orientacyjna obejmuje pełne oceny od 1 do 6 z podaną wagą.','block-note'));
    };
    view.append(searchBox('Szukaj przedmiotu lub oceny', gradeQuery, value => { gradeQuery = value; produce(); }), output);
    produce();
  }

  const allEvents = () => [...rows('events'), ...rows('homework')].filter(row => row.date)
    .sort((a,b) => (a.date + text(a.time)).localeCompare(b.date + text(b.time)));
  const testEvent = row => /(sprawdzian|kartkówk|praca klasowa|test|egzamin)/i.test(join([row.kind,row.title,row.description]));
  const isHomework = row => text(row.id).startsWith('h');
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
        if (connected) {
          const actions = node('div', '', 'filters');
          const id = encodeURIComponent(event.id);
          if (event.date >= today) actions.append(link('Przypomnienie', '/action/reminder?id=' + id, 'secondary'));
          actions.append(link('Dodaj do kalendarza', '/action/calendar?id=' + id, 'secondary'));
          actions.append(link('Zapisz plik .ics', '/action/ics?id=' + id, 'secondary'));
          details.append(actions);
        }
      } });
  }

  function eventsPage() {
    page('Terminy', 'Sprawdziany, wydarzenia i zadania');
    globalStatus();
    view.append(toggleGroup([['all','Wszystkie'],['tests','Sprawdziany'],['homework','Zadania'],['done','Zrobione']], eventMode,
      mode => { eventMode = mode; render(); }, 'Typ terminu'));
    view.append(button(futureOnly ? 'Pokaż także minione' : 'Pokaż nadchodzące', () => { futureOnly = !futureOnly; render(); }, 'text-button'));
    if (eventMode !== 'homework') health('events');
    if (eventMode !== 'tests') health('homework');
    let list = allEvents().filter(row => (eventMode === 'all' || (eventMode === 'done' ? completed.has(row.id)
      : eventMode === 'homework' ? isHomework(row) : !isHomework(row) && testEvent(row)))
      && (!futureOnly || eventMode === 'done' || row.date >= today));
    if (!futureOnly) list = [...list].reverse();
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
    view.append(toggleGroup([['inbox','Wiadomości'],['notices','Ogłoszenia']], mailbox,
      choice => { mailbox = choice; unreadOnly = false; mailQuery = ''; render(); }, 'Skrzynka'));
    health(mailbox === 'inbox' ? 'mail' : 'notices');
    const output = node('div');
    const produce = () => {
      output.replaceChildren();
      const term = lowercase(mailQuery).trim();
      const list = rows(mailbox === 'inbox' ? 'mail' : 'notices')
        .filter(item => (!unreadOnly || item.unread) && lowercase(join([item.title,item.sender])).includes(term));
      if (mailbox === 'inbox') stack(list.map(item => entry({title:item.title, meta:join([item.sender,formatted(item.date)]),
        badge:'✉', unread:item.unread, action:() => openMail(item)})), 'Brak pasujących wiadomości.', output);
      else stack(list.map(item => entry({title:item.title, meta:formatted(item.date), badge:'▤',
        action:() => { open(item.title || 'Ogłoszenie'); line(formatted(item.date)); body(item.description); }})), 'Brak pasujących ogłoszeń.', output);
    };
    if (mailbox === 'inbox') view.append(button(unreadOnly ? 'Pokaż wszystkie' : 'Tylko nieprzeczytane',
      () => { unreadOnly = !unreadOnly; render(); }, 'text-button'));
    view.append(searchBox('Szukaj w skrzynce', mailQuery, value => { mailQuery = value; produce(); }), output);
    produce();
    if (connected && mailbox === 'inbox') view.append(link('Pełna skrzynka i odpowiedzi w Librusie', '/action/messages', 'text-button'));
  }

  async function openMail(item) {
    const version = open(item.title || 'Wiadomość');
    line(join([item.sender, formatted(item.date)]));
    if (!connected) {
      item.unread = false;
      body(item.body || item.preview);
      render();
      return;
    }
    const status = node('p','Wczytuję wiadomość…','detail-line');
    details.append(status);
    try {
      const result = await call('/api/message?id=' + encodeURIComponent(item.id));
      item.unread = false;
      if (tab === 'mail') render();
      if (!dialog.open || version !== modalVersion) return;
      status.remove();
      body(result.body || item.preview || 'Pusta wiadomość.');
      if (result.attachments?.length) {
        line('Załączniki · ' + result.attachments.join(', '));
        details.append(link('Otwórz w Librusie', '/action/messages', 'secondary'));
      }
    } catch (error) {
      if (!dialog.open || version !== modalVersion) return;
      status.textContent = emptyText[error.message] || emptyText.network;
      body(item.preview);
      details.append(link('Otwórz w Librusie', '/action/messages', 'secondary'));
    }
  }

  async function call(path) {
    const response = await fetch(path, { cache:'no-store' });
    if (!response.ok) throw new Error('network');
    const data = await response.json();
    if (!data.ok) throw new Error(data.error || 'network');
    return data;
  }

  function adopt(state) {
    const previousId = data?.student?.id;
    connected = state.connected;
    offlineEnabled = state.offlineEnabled;
    fromDisk = state.fromDisk;
    data = connected ? state.data : demo ? window.schoolDemo(today) : null;
    if (previousId !== data?.student?.id) loadTasks();
    $('refresh').hidden = !connected;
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
    if (!connected) {
      body('Połącz konto ucznia lub rodzica w Librus Synergia.');
      details.append(link('Połącz z Librusem', '/action/login'));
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
      if (b.dataset.tab === tab) b.setAttribute('aria-current','page');
      else b.removeAttribute('aria-current');
    }
    ({today:todayPage,plan:planPage,grades:gradesPage,events:eventsPage,mail:mailPage}[tab])();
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
    if (tab !== 'today') { setTab('today'); return true; }
    return false;
  };

  window.openSchoolEvents = () => { eventMode = 'all'; setTab('events'); return true; };
  window.onDiaryResume = () => {
    if (connected && !dialog.open && Date.now() - lastAttemptAt > 10 * 60 * 1000) refresh();
  };

  window.onSchoolSignIn = async () => {
    revision++;
    busy = false; failure = ''; weekError = ''; weekTarget = '';
    if (dialog.open) dialog.close();
    try { adopt(await call('/api/state')); } catch { return; }
    setTab('today');
    refresh();
  };

  window.onSchoolSignOut = async () => {
    revision++;
    try {
      for (const key of Object.keys(localStorage)) if (key.startsWith('school:done:')) localStorage.removeItem(key);
    } catch { /* optional */ }
    busy = false; failure = ''; weekError = ''; weekTarget = '';
    $('refresh').disabled = false;
    try { adopt(await call('/api/state')); } catch { return; }
    setTab('today');
    toast('Odłączono konto.');
  };

  async function start() {
    try { demo = localStorage.getItem('hide-demo') !== 'true'; } catch { /* optional */ }
    data = demo ? window.schoolDemo(today) : null;
    if (native) {
      try { adopt(await call('/api/state')); }
      catch { failure = 'network'; }
    }
    loadTasks();
    render();
    if (connected) refresh();
  }
  start();
})();
