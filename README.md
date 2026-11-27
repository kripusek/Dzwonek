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

[Logowanie i funkcje Librusa](https://portal.librus.pl/artykuly/jak-zalogowac-sie-do-aplikacji-mobilnej-librus) · [Opis odpowiedzi Synergii](https://github.com/MichalZaniewicz/librus-synergia/tree/main/docs)
