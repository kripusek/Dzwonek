(() => {
  function day(value, offset) {
    const at = new Date(value + 'T12:00:00Z');
    at.setUTCDate(at.getUTCDate() + offset);
    return at.toISOString().slice(0, 10);
  }

  window.schoolDemo = function (today) {
    const monday = day(today, -((new Date(today + 'T12:00:00Z').getUTCDay() + 6) % 7));
    const course = [
      ['Matematyka', '24', '08:00', '08:45'], ['Język polski', '31', '08:55', '09:40'],
      ['Język angielski', '12', '09:50', '10:35'], ['Informatyka', '18', '10:50', '11:35'],
      ['Biologia', '20', '11:45', '12:30'], ['Historia', '21', '12:40', '13:25']
    ];
    const lessons = {};
    for (let i = -7; i < 21; i++) {
      const date = day(monday, i);
      const weekDay = ((i % 7) + 7) % 7;
      lessons[date] = weekDay > 4 ? [] : course.map(([name, room, from, to], index) => ({
        period: String(index + 1), name, room, from, to, teacher: index === 0 ? 'Anna Nowak' : '',
        status: weekDay === 2 && index === 3 ? 'changed' : weekDay === 4 && index === 5 ? 'canceled' : 'regular',
        note: weekDay === 2 && index === 3 ? 'Zmiana sali' : ''
      }));
    }
    const next = offset => {
      let date = day(today, offset);
      while ([0, 6].includes(new Date(date + 'T12:00:00Z').getUTCDay())) date = day(date, 1);
      return date;
    };
    return {
      student: {id:'demo', name:'Konto przykładowe'},
      gradingSystem: {plus:.5, minus:.25, zero:false},
      lessons,
      grades: [
        {id:'d1', subject:'Matematyka', value:'5', category:'Praca klasowa', date:day(today,-1), weight:'3', counts:true, semester:'1', teacher:'Anna Nowak', comment:'Dobrze rozwiązane zadania.'},
        {id:'d2', subject:'Język angielski', value:'4+', category:'Wypowiedź ustna', date:day(today,-2), weight:'2', counts:true, semester:'1'},
        {id:'d3', subject:'Matematyka', value:'4', category:'Kartkówka', date:day(today,-5), weight:'2', counts:true, semester:'1'},
        {id:'d4', subject:'Biologia', value:'5', category:'Projekt', date:day(today,-8), weight:'2', counts:true, semester:'1'},
        {id:'d5', subject:'Język polski', value:'6', category:'Aktywność', date:day(today,-11), weight:'1', counts:true, semester:'1'}
      ],
      events: [
        {id:'e1', title:'Ułamki i procenty', kind:'Sprawdzian', subject:'Matematyka', date:next(1), time:'08:00', description:'Dział 3. Zabierz kalkulator.'},
        {id:'e2', title:'Słówka z rozdziału 4', kind:'Kartkówka', subject:'Język angielski', date:next(3), time:'09:50'},
        {id:'e3', title:'Wyjście do biblioteki', kind:'Wycieczka', subject:'', date:next(6), time:'10:00'}
      ],
      homework: [
        {id:'h1', title:'Charakterystyka bohatera', kind:'Zadanie domowe', subject:'Język polski', date:next(2), description:'Przygotuj tekst na pół strony.'},
        {id:'h2', title:'Powtórka z fotosyntezy', kind:'Zadanie domowe', subject:'Biologia', date:next(5), description:'Zadania 1–3 ze strony 42.'}
      ],
      attendance: [
        {id:'a1', date:day(today,-12), subject:'Historia', period:'6', label:'Nieobecność usprawiedliwiona', absent:true, present:false, semester:'1'},
        {id:'a2', date:day(today,-10), subject:'Matematyka', period:'1', label:'Spóźnienie', absent:false, present:true, semester:'1'},
        ...Array.from({length:9}, (_, i) => ({id:'ob-'+i, date:day(today,-i-1),
          subject:i < 5 ? 'Historia' : 'Matematyka', period:i < 5 ? '6' : '1', label:'Obecność', ordinary:true,
          present:true, semester:'1'}))
      ],
      notes: [{id:'u1',title:'Pochwała',date:day(today,-3),teacher:'Anna Nowak',
        description:'Samodzielne przygotowanie materiałów do projektu.',sentiment:'positive'}],
      mail: [
        {id:'m1', title:'Zmiana sali na informatyce', sender:'Sekretariat', date:today, unread:true, preview:'Najbliższe zajęcia odbędą się w sali 18.', body:'Najbliższe zajęcia odbędą się w sali 18. Godzina zajęć pozostaje taka jak w planie.'},
        {id:'m2', title:'Materiały do pracy klasowej', sender:'Anna Nowak', date:day(today,-2), unread:true, preview:'Przypominam o zadaniach powtórzeniowych.', body:'Przypominam o zadaniach powtórzeniowych ze stron 42 i 43.'}
      ],
      notices: [{id:'n1', title:'Dyżur biblioteki', date:day(today,-3), description:'W tym tygodniu biblioteka jest otwarta do 15:30.'}],
      lucky: {number:'17', date:today}, health:{},
      'module-topics': [{id:'topic1',title:'Ułamki dziesiętne',subject:'Matematyka',date:day(today,-2),badge:'1'}],
      'module-planned': [{id:'lesson1',title:'Porównywanie ułamków',subject:'Matematyka',date:next(1),badge:'1'}],
      'module-excuses': [{id:'excuse1',title:'Zaakceptowane',date:day(today,-12),description:'Zgłoszenie szkolne (dane przykładowe).'}],
      'module-points': [{id:'point1',title:'Biologia',subject:'Projekt',date:day(today,-8),badge:'9,5/10'}]
    };
  };
})();
