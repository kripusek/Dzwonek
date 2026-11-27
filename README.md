# Dzwonek

Aplikacja **od kripuska** na Androida z własnym, mobilnym widokiem dziennika Librus Synergia. Na ekranie „Dziś w szkole” widać następną lekcję, najbliższe terminy i ostatnie oceny.

<img src="docs/dzis.png" width="350" alt="Ekran Dziś w szkole z danymi przykładowymi">

## Funkcje

- Plan dnia i tygodnia z godzinami, salami, zastępstwami i odwołanymi lekcjami.
- Oceny z kategoriami, wagami i komentarzami, filtrowanie po przedmiocie lub semestrze, uwagi i podsumowanie frekwencji.
- Terminarz sprawdzianów i zadań domowych. Oznaczenie zadania jako zrobionego zapisuje się w Dzwonku.
- Lokalne przypomnienia o wybranych terminach, dodawanie ich do kalendarza oraz zapis pliku `.ics`. Android może dostarczyć przypomnienie z opóźnieniem wynikającym z ustawień baterii.
- Podgląd ostatnich 30 wiadomości i ogłoszeń, filtr nieprzeczytanych oraz otwieranie pełnej treści. Otwarcie wiadomości oznacza ją w Librusie jako przeczytaną. Odpowiedzi i załączniki można obsłużyć w skrzynce Librusa.
- Opcjonalny, zaszyfrowany podgląd offline planu, ocen, frekwencji i terminów.
- Dane przykładowe dostępne od pierwszego uruchomienia. Są opisane jako przykład.

## Zakres funkcji względem aplikacji Librus

| Funkcja | Dostęp w Dzwonku |
| --- | --- |
| Biurko, oceny, uwagi, szczęśliwy numerek, plan, zastępstwa i ogłoszenia | Własne widoki. Biurko ma przełącznik Dziś/Jutro. |
| Oś czasu i wyszukiwanie | Filtrowana oś czasu i wyszukiwarka w pobranych danych. |
| Moje cele, średnie i frekwencja | Cele ocen oraz średnie proste i ważone według przedmiotów. Wagi kategorii można zmienić lokalnie. Frekwencja pokazuje procent z zapisanych obecności i nieobecności, podział na przedmioty, filtry semestru i daty wpisów. |
| Terminarz i zadania | Widok listy i tygodnia, własne wydarzenia na urządzeniu, odhaczanie zadań i eksport do kalendarza. |
| Przypomnienia | Lokalne, z możliwością wyboru daty i godziny, dla terminów, lekcji, wiadomości i ogłoszeń. |
| Multikonto | Do pięciu osobnych sesji Synergii. Wymaga Android System WebView z obsługą profili. Każde konto loguje się osobno. |
| Powiadomienia o zmianach | Okresowe sprawdzanie przez Androida co około 30 minut, zależnie od warunków i ustawień urządzenia. Wybór kategorii i opcjonalna cisza 22:00–07:00. Pierwsze sprawdzenie zapisuje stan początkowy. |
| Skrzynka | Podgląd ostatnich 30 wiadomości, wyszukiwanie i lokalne przypinanie. Pełna skrzynka, wysłane, odpowiedzi i pisanie działają w oknie oficjalnej Synergii. |
| e-Usprawiedliwienia, odsyłanie prac, materiały lekcji | Oficjalne formularze w oknie Synergii. Wybór plików i pobieranie załączników z obsługiwanych domen Librusa. Dostęp zależy od konta i szkoły. |
| Wygląd, skórki i awatar | Motyw jasny, ciemny lub systemowy, trzy kolory i awatar przypisany do konta na urządzeniu. |
| LibrusGO, faktury i zajęcia dodatkowe | Skrót do oficjalnego portalu LibrusGO. Obowiązuje jego logowanie. |
| e-legitymacja, SMART DODATKI i zakupy | Dzwonek otwiera oficjalną aplikację do przesłania zdjęcia. Zarządzanie usługami jest dostępne przez Konto LIBRUS. |

Dzwonek korzysta z okresowych sprawdzeń. Natychmiastowy push Librusa i synchronizacja ustawień użytkownika w chmurze pozostają funkcjami oficjalnej usługi. Testy demonstracyjne wykorzystują dane fikcyjne. Wysyłanie, odbiór załączników i funkcje zależne od uprawnień szkoły wymagają sprawdzenia na prawdziwym koncie.

W **Oceny → Frekwencja** wybierz okres lub przedmiot. Dzwonek liczy procent z pobranych wpisów i używa klasyfikacji obecności szkoły. Jeżeli w danym zestawieniu są tylko nieobecności albo brakuje typów wpisów, procent pozostaje niedostępny. W **Oceny → Średnie** można porównać średnią prostą i ważoną oraz zmienić wagi w kalkulatorze. Oceny z plusem i minusem są uwzględniane, gdy Librus udostępni skalę szkoły. Wyniki są orientacyjne.

## Logowanie

Wybierz **Konto → Połącz z Librusem** i zaloguj się do konta Synergia na oficjalnej stronie Librusa. Jeśli po ustawieniu preferencji prywatności zobaczysz stronę rodzinną, wybierz **Formularz**. Po zalogowaniu aplikacja zweryfikuje sesję. Możesz też wybrać **Sprawdź logowanie**.

Dzwonek pobiera dane bezpośrednio z Librusa i korzysta z sesji utworzonej przez oficjalny formularz. Hasło jest wpisywane wyłącznie na stronie Librusa. Dane offline są opcjonalne i obejmują plan, oceny, terminy oraz frekwencję. Opcja **Odłącz konto** usuwa sesję, zapis offline i przypomnienia. Dostępność modułów zależy od szkoły i konta.

## APK

Pobierz `Dzwonek.apk` z [wydań GitHuba](https://github.com/kripusek/Dzwonek/releases) i otwórz plik na telefonie z Androidem 8 lub nowszym. Możesz też zainstalować go przez ADB.

```sh
adb install -r Dzwonek.apk
```

## Budowanie

Wymagane są JDK 17 lub nowszy oraz Android SDK z platformą 36. Ustaw `ANDROID_HOME` lub wpisz ścieżkę SDK w `local.properties`.

```powershell
.\gradlew.bat assembleDebug lintDebug
```

Na Linuksie i macOS uruchom `./gradlew assembleDebug lintDebug`. Gradle zapisuje pakiet w `app/build/outputs/apk/debug/app-debug.apk`.

## Źródła

[Oficjalna aplikacja i lista funkcji](https://play.google.com/store/apps/details?hl=pl&id=pl.librus.synergiaDru2) · [Dodatkowe funkcje aplikacji](https://portal.librus.pl/rodzina/artykuly/dodatkowe-funkcje-aplikacji) · [Frekwencja.edu.pl](https://frekwencja.edu.pl/) · [Opis odpowiedzi Synergii](https://github.com/MichalZaniewicz/librus-synergia/tree/main/docs)
