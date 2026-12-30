package io.github.kiwedmix.replay;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** UI labels only. Call it for explicit static UI strings, never for a story, profile or user input. */
final class ReplayLocale {
    private static final Map<String,String[]> TABLE = load();

    private ReplayLocale() {}
    static String normalize(String language) {
        if (language == null) return "ru";
        return switch (language.trim().toLowerCase(Locale.ROOT)) {
            case "en" -> "en";
            case "de" -> "de";
            default -> "ru";
        };
    }

    /** Names are deliberately native so every person can find their language. */
    static String languageName(String language) {
        return switch (normalize(language)) {
            case "en" -> "English";
            case "de" -> "Deutsch";
            default -> "Русский";
        };
    }

    static String tr(String language, String russian) {
        String code = normalize(language);
        if ("ru".equals(code) || russian == null) return russian;
        String[] row = TABLE.get(russian);
        return row == null ? russian : row["en".equals(code) ? 0 : 1];
    }

    /** Covers known app errors without showing arbitrary network/system diagnostics. */
    static String error(String language, String russian) {
        if (russian != null) {
            if (TABLE.containsKey(russian)) return tr(language, russian);
            String prefix = "Провайдер вернул ошибку HTTP ";
            if (russian.startsWith(prefix) && russian.substring(prefix.length()).matches("[0-9]{3}[.]")) {
                return String.format(Locale.ROOT, tr(language, prefix + "%s."), russian.substring(prefix.length(),prefix.length()+3));
            }
            String postSuffix = " не может быть пустым.";
            if (russian.startsWith("Пост ") && russian.endsWith(postSuffix)) {
                String index = russian.substring("Пост ".length(),russian.length()-postSuffix.length());
                if (index.matches("[0-9]{1,6}")) {
                    return String.format(Locale.ROOT,tr(language,"Пост %d не может быть пустым."),Integer.parseInt(index));
                }
            }
        }
        return tr(language, "Не удалось выполнить запрос. Можно повторить.");
    }

    private static Map<String,String[]> load() {
        Map<String,String[]> rows = new HashMap<>();
        for (String line : String.join("\n",SOURCE,PROVIDER_SOURCE).split("\\n")) {
            if (line.isBlank()) continue;
            String[] row = line.split("[|]", -1);
            if (row.length != 3 || row[0].isEmpty())
                throw new IllegalStateException("Invalid Replay translation row: " + line);
            if (rows.put(row[0], new String[]{row[1],row[2]}) != null)
                throw new IllegalStateException("Duplicate Replay translation row: " + row[0]);
        }
        return Map.copyOf(rows);
    }

    // Russian source label | English | German. These are rendered by explicit UI call sites.
    private static final String SOURCE = """
Длина ответа|Response length|Antwortlänge
Ограничивать контекст Replay|Limit Replay context|Replay-Kontext begrenzen
Если отключено, отправляется вся история, включая старые посты. Лимиты модели и расход токенов провайдера сохраняются.|When off, the whole story is sent, including older posts. Provider model limits and token usage still apply.|Ist die Begrenzung aus, wird die ganze Geschichte einschließlich älterer Beiträge gesendet. Modelllimits und Tokenverbrauch des Anbieters gelten weiterhin.
Полная история. Резерв ответа: %d токенов.|Full story. Reply reserve: %d tokens.|Ganze Geschichte. Antwortreserve: %d Token.
Ограничение контекста Replay отключено.|Replay context limit is off.|Replay-Kontextbegrenzung ist aus.
Вход ≈ %d токенов + резерв %d; лимит провайдера зависит от модели.|Input ≈ %d tokens + reserve %d; provider limit depends on the model.|Eingabe ≈ %d Token + Reserve %d; Anbieterlimit hängt vom Modell ab.
Минимум слов|Minimum words|Min. Wörter
Максимум слов|Maximum words|Max. Wörter
Без ограничения|No target|Kein Ziel
Оставь 0 или пустое поле, чтобы не задавать границу. Это ориентир для модели, а не строгий лимит. При обрыве длинных ответов увеличь резерв в памяти новеллы.|Leave a field blank or enter 0 for no target. This guides the model, rather than enforcing a strict limit. If long replies are cut off, increase the response reserve in Story memory.|Lass ein Feld leer oder gib 0 ein, um keine Grenze vorzugeben. Dies ist ein Richtwert für das Modell, kein striktes Limit. Werden lange Antworten abgeschnitten, erhöhe die Antwortreserve im Novellengedächtnis.
Укажи целое число от 1 до %d, 0 или оставь поле пустым.|Enter a whole number from 1 to %d, 0, or leave the field blank.|Gib eine ganze Zahl von 1 bis %d oder 0 ein oder lass das Feld leer.
Максимум не может быть меньше минимума.|The maximum cannot be smaller than the minimum.|Das Maximum darf nicht kleiner als das Minimum sein.
Монохромный режим|Monochrome mode|Monochrom-Modus
Градации серого вместо цветного акцента. Выбранные оттенки и фотографии сохраняются.|Grayscale instead of colored accents. Your chosen hues and photos are preserved.|Graustufen statt farbiger Akzente. Gewählte Farbtöne und Fotos bleiben erhalten.
Монохромный режим включён в общих настройках. Оттенок новеллы сохранён, но сейчас применяется только яркость.|Monochrome mode is enabled in general settings. The story hue is preserved; only brightness is applied for now.|Der Monochrom-Modus ist in den allgemeinen Einstellungen aktiviert. Der Farbton der Novelle bleibt gespeichert; derzeit gilt nur die Helligkeit.
Градации серого|Grayscale tones|Graustufen
Серый фон 1|Gray background 1|Grauer Hintergrund 1
Серый фон 2|Gray background 2|Grauer Hintergrund 2
Дождись ответа.|Wait for the reply.|Warte auf die Antwort.
Личная библиотека|Personal library|Persönliche Bibliothek
Настройки новеллы|Story settings|Novelleneinstellungen
Отмена|Cancel|Abbrechen
Закрыть|Close|Schließen
Новеллы|Stories|Novellen
Персонажи|Characters|Figuren
Библиотека сеттингов|World library|Weltenbibliothek
Настройки|Settings|Einstellungen
Открытый раздел|Current section|Aktueller Bereich
Не удалось прочитать локальные данные. Запись отключена, чтобы не потерять файлы.|Local data could not be read. Saving is disabled to protect your files.|Die lokalen Daten konnten nicht gelesen werden. Zum Schutz deiner Dateien ist das Speichern deaktiviert.
Новая новелла|New story|Neue Novelle
К звёздам и безднам|To the stars and the abyss|Hin zu Sternen und Abgründen
Назад к папкам|Back to folders|Zurück zu den Ordnern
Мои новеллы|My stories|Meine Novellen
Переименовать папку|Rename folder|Ordner umbenennen
Здесь пока тихо.|It's quiet here for now.|Hier ist es noch still.
Новая папка|New folder|Neuer Ordner
Папка: %s|Folder: %s|Ordner: %s
Пустая папка|Empty folder|Leerer Ordner
Открыть папку|Open folder|Ordner öffnen
Ходов: %d|Turns: %d|Spielzüge: %d
Продолжить|Continue|Fortsetzen
Открыть|Open|Öffnen
Новый персонаж|New character|Neue Figur
Не удалось сохранить персонажа.|Could not save the character.|Die Figur konnte nicht gespeichert werden.
Пока нет персонажей.|No characters yet.|Noch keine Figuren.
Карточка персонажа|Character profile|Figurenprofil
Сохранить|Save|Speichern
Карточка не сохранилась.|Could not save the profile.|Das Profil konnte nicht gespeichert werden.
Возраст: %s|Age: %s|Alter: %s
Активный персонаж|Active character|Aktive Figur
Удалить карточку?|Delete this profile?|Dieses Profil löschen?
Персонаж исчезнет из библиотеки. В уже созданных новеллах карточка останется.|The profile will be removed from the library. It will remain in existing stories.|Das Profil wird aus der Bibliothek entfernt. In bestehenden Novellen bleibt es erhalten.
Удалить|Delete|Löschen
Не удалось удалить карточку.|Could not delete the profile.|Das Profil konnte nicht gelöscht werden.
Добавить|Add|Hinzufügen
Имя|Name|Name
Например, Мира Вейл|For example, Mira Vale|Zum Beispiel: Mira Vale
Возраст|Age|Alter
Например, 29|For example, 29|Zum Beispiel: 29
Профессия|Occupation|Beruf
Например, архивист|For example, archivist|Zum Beispiel: Archivarin
Описание|Description|Beschreibung
Вставь или напиши описание и характер|Paste or write a description and personality traits|Füge eine Beschreibung und Charakterzüge ein oder schreibe sie selbst.
Укажи целое число от 18 или оставь поле пустым|Enter a whole number of 18 or higher, or leave this blank|Gib eine ganze Zahl ab 18 ein oder lass das Feld leer.
Добавить фото персонажа|Add character photo|Figurenfoto hinzufügen
Заменить фото персонажа|Replace character photo|Figurenfoto ersetzen
Нажми, чтобы добавить фото|Tap to add a photo|Tippen, um ein Foto hinzuzufügen
Нажми, чтобы заменить; удерживай для удаления|Tap to replace; hold to remove|Tippen zum Ersetzen, gedrückt halten zum Entfernen
Готовлю аватарку…|Preparing portrait…|Porträt wird vorbereitet …
Не удалось открыть выбор фото.|Could not open the photo picker.|Die Fotoauswahl konnte nicht geöffnet werden.
Убрать фото|Remove photo|Foto entfernen
Проанализировать текст|Analyze text|Text analysieren
Вставь описание персонажа|Paste a character description|Füge eine Figurenbeschreibung ein.
Анализирую персонажа…|Analyzing character…|Figur wird analysiert …
Укажи имя|Enter a name|Gib einen Namen ein.
Чужие письма|Someone Else's Letters|Fremde Briefe
Карта приливов|Chart of the Tides|Karte der Gezeiten
Соль и пепел|Salt and Ash|Salz und Asche
Дом на краю ночи|House at the Edge of Night|Das Haus am Rand der Nacht
Город под стеклом|City Under Glass|Stadt unter Glas
20-й век|the 20th century|das 20. Jahrhundert
конец XVIII века|the late 18th century|das späte 18. Jahrhundert
1890-е годы|the 1890s|die 1890er-Jahre
далёкое будущее|the distant future|die ferne Zukunft
наши дни|the present day|die Gegenwart
Северный порт, туман и закрытая гавань|A northern port, fog, and a closed harbor|Ein nördlicher Hafen, Nebel und eine gesperrte Bucht
Города движутся по соляной пустыне|Cities move across a salt desert|Städte ziehen durch eine Salzwüste
Империя, где письма идут назад во времени|An empire where letters travel backwards in time|Ein Reich, in dem Briefe rückwärts durch die Zeit reisen
Город без солнца под стеклянным куполом|A sunless city beneath a glass dome|Eine Stadt ohne Sonne unter einer Glaskuppel
Острова после великого потопа|Islands after the great flood|Inseln nach der großen Flut
В бухте погас маяк. У двери лежал конверт.|The lighthouse in the bay went dark. An envelope lay by the door.|Der Leuchtturm in der Bucht erlosch. Vor der Tür lag ein Umschlag.
На карте внезапно исчезла станция.|A station suddenly vanished from the map.|Plötzlich verschwand ein Bahnhof von der Karte.
Кто-то дважды постучал в запертую дверь.|Someone knocked twice on the locked door.|Jemand klopfte zweimal an die verschlossene Tür.
Последняя лодка вернулась без команды.|The last boat returned without its crew.|Das letzte Boot kehrte ohne Besatzung zurück.
На площади часы пробили тринадцать.|The clock in the square struck thirteen.|Die Uhr auf dem Platz schlug dreizehn.
Например, %s|For example, %s|Zum Beispiel: %s
01 / НАЗВАНИЕ|01 / TITLE|01 / TITEL
Название новеллы|Story title|Titel der Novelle
02 / ПЕРСОНАЖИ|02 / CHARACTERS|02 / FIGUREN
Не выбран|Not selected|Nicht ausgewählt
АКТИВНЫЙ|ACTIVE|AKTIV
В составе|In this story|In dieser Novelle
Редактировать|Edit|Bearbeiten
Карточка в этой новелле|Profile in this story|Profil in dieser Novelle
Редактировать карточку: %s|Edit profile: %s|Profil bearbeiten: %s
Убрать|Remove|Entfernen
Убрать персонажа из новеллы?|Remove this character from the story?|Figur aus der Novelle entfernen?
Карточка вне этой новеллы не изменится.|The profile outside this story won't change.|Das Profil außerhalb dieser Novelle bleibt unverändert.
Убрать персонажа: %s|Remove character: %s|Figur entfernen: %s
Эта карточка уже в составе.|This profile is already in the story.|Dieses Profil gehört bereits zur Novelle.
Создать нового персонажа|Create a character|Neue Figur erstellen
Выбрать из библиотеки|Choose from library|Aus der Bibliothek auswählen
В библиотеке ещё нет персонажей.|The library doesn't have any characters yet.|Die Bibliothek enthält noch keine Figuren.
Добавить из библиотеки|Add from library|Aus der Bibliothek hinzufügen
03 / СЕТТИНГ|03 / SETTING|03 / WELT
Эпоха|Era|Epoche
Описание мира|World description|Weltbeschreibung
04 / ТОН ИСТОРИИ|04 / STORY TONE|04 / ERZÄHLTON
05 / ОТПРАВНАЯ ТОЧКА|05 / OPENING SCENE|05 / AUFTAKT
Этот текст станет началом новеллы.|This text will open your story.|Dieser Text eröffnet deine Novelle.
Первый абзац или сцена|First paragraph or scene|Erster Absatz oder erste Szene
Помощь ИИ: отправная точка|AI help: opening scene|KI-Hilfe: Auftakt
Отправная точка|Opening scene|Auftakt
Полный рандом|Surprise me|Überrasch mich
Улучшить текст|Improve text|Text verbessern
Готовлю отправную точку…|Preparing the opening scene…|Auftakt wird vorbereitet …
06 / ОФОРМЛЕНИЕ|06 / APPEARANCE|06 / DARSTELLUNG
Акцент из общих настроек|Use the global accent color|Globale Akzentfarbe verwenden
Настроить акцент новеллы|Set the story's accent color|Akzentfarbe der Novelle einstellen
Оттенок %d° • Яркость %d%%|Hue %d° • Brightness %d%%|Farbton %d° • Helligkeit %d%%
Создать историю|Create story|Novelle erstellen
Укажи название|Enter a title|Gib einen Titel ein.
Нужно начало новеллы|Add an opening scene|Füge einen Auftakt hinzu.
Выбери активного персонажа.|Choose an active character.|Wähle eine aktive Figur aus.
Подбираю первые варианты…|Preparing the first options…|Erste Möglichkeiten werden vorbereitet …
История не сохранилась.|Could not save the story.|Die Novelle konnte nicht gespeichert werden.
Тон истории|Story tone|Erzählton
Добавь любые метки, например: флафф, ангст, медленное развитие.|Add any tags, such as fluff, angst, or slow burn.|Füge beliebige Tags hinzu, zum Beispiel Fluff, Angst oder Slow Burn.
Добавить метку|Add tag|Tag hinzufügen
Новая метка тона|New tone tag|Neuer Ton-Tag
Добавить метку тона|Add a tone tag|Ton-Tag hinzufügen
Убрать метку: %s|Remove tag: %s|Tag entfernen: %s
Помощь ИИ: сеттинг|AI help: setting|KI-Hilfe: Welt
Сеттинг|Setting|Welt
Готовлю мир…|Preparing the world…|Die Welt wird vorbereitet …
Из библиотеки|From library|Aus der Bibliothek
Нет сохранённых сеттингов.|No saved worlds.|Keine gespeicherten Welten.
Выбрать сеттинг|Choose setting|Welt auswählen
В библиотеку|Add to library|In die Bibliothek
Сохранить сеттинг в библиотеке|Save setting to library|Welt in der Bibliothek speichern
Новый сеттинг|New setting|Neue Welt
Здесь пока нет сеттингов.|No worlds here yet.|Hier gibt es noch keine Welten.
Сеттинг: %s|Setting: %s|Welt: %s
Удалить сеттинг?|Delete this setting?|Diese Welt löschen?
Новеллы останутся без изменений.|Your stories will not change.|Deine Novellen bleiben unverändert.
Не сохранилось.|Could not save the change.|Die Änderung konnte nicht gespeichert werden.
Название|Title|Titel
Нужно название|Enter a title|Gib einen Titel ein.
Название папки|Folder name|Ordnername
Создать|Create|Erstellen
Папка не найдена.|Folder not found.|Ordner nicht gefunden.
Без папки|No folder|Kein Ordner
Переместить новеллу|Move story|Novelle verschieben
Сохранить и в библиотеке?|Save to the library too?|Auch in der Bibliothek speichern?
Персонаж уже добавлен в эту новеллу.|The character is already in this story.|Die Figur wurde bereits zu dieser Novelle hinzugefügt.
Отменить|Cancel|Abbrechen
Библиотека не сохранилась.|Could not save the library.|Die Bibliothek konnte nicht gespeichert werden.
Qwen 3.8 27B есть на бесплатном плане Groq. Лимиты видны в аккаунте.|Qwen 3.8 27B is available on Groq's free plan. Check your account for limits.|Qwen 3.8 27B ist im kostenlosen Groq-Tarif verfügbar. Deine Limits stehen im Konto.
Для бесплатного режима используй openrouter/free или модель с суффиксом :free.|For free access, use openrouter/free or a model ending in :free.|Für den kostenlosen Zugang nutze openrouter/free oder ein Modell mit der Endung :free.
Пробный доступ к Kimi и Qwen зависит от квоты и доступности в NVIDIA API Catalog.|Trial access to Kimi and Qwen depends on quotas and availability in the NVIDIA API Catalog.|Der Testzugang zu Kimi und Qwen hängt von Kontingent und Verfügbarkeit im NVIDIA API Catalog ab.
Для старта заявлен $1 пробных кредитов. Это не постоянный бесплатный тариф.|The advertised introductory credit is $1. This is not an ongoing free plan.|Das beworbene Startguthaben beträgt 1 US-Dollar. Das ist kein dauerhaft kostenloser Tarif.
Прямой API DeepSeek платный. Для пробы проверь кредиты SiliconFlow.|DeepSeek's direct API is paid. Check SiliconFlow for trial credits.|Die direkte DeepSeek-API ist kostenpflichtig. Prüfe, ob SiliconFlow Testguthaben anbietet.
Прямой API Kimi платный. Для пробы проверь вариант NVIDIA NIM.|Kimi's direct API is paid. Check NVIDIA NIM for a trial option.|Die direkte Kimi-API ist kostenpflichtig. Für einen Test kommt NVIDIA NIM infrage.
Нужен ключ региона Singapore. Стартовая квота действует только для подходящих аккаунтов; проверь её перед использованием.|A Singapore-region key is required. Check your eligibility for the introductory quota before use.|Du brauchst einen Schlüssel für die Region Singapur. Prüfe vorab, ob dein Konto für das Startkontingent berechtigt ist.
Ключ не читается. Введи его заново в настройках.|The key could not be read. Enter it again in Settings.|Der Schlüssel konnte nicht gelesen werden. Gib ihn in den Einstellungen erneut ein.
МОДЕЛИ|MODELS|MODELLE
В Демо всё происходит на устройстве. Если выберешь реального провайдера, он получит нужные для продолжения данные истории.|Demo mode runs on your device. If you choose a provider, it receives the story data it needs to continue.|Der Demomodus läuft auf deinem Gerät. Wenn du einen Anbieter auswählst, erhält er die Daten, die er zum Fortsetzen der Novelle benötigt.
ID модели|Model ID|Modell-ID
Новый API-ключ|New API key|Neuer API-Schlüssel
Где получить API-ключ|Where to get an API key|Wo es einen API-Schlüssel gibt
Не удалось открыть браузер.|Could not open the browser.|Der Browser konnte nicht geöffnet werden.
Подставить Qwen|Use Qwen|Qwen übernehmen
Подставить Kimi|Use Kimi|Kimi übernehmen
Открыть Google AI Studio|Open Google AI Studio|Google AI Studio öffnen
Подставить Qwen 4|Use Qwen 4|Qwen 4 übernehmen
Подставить Qwen 3.8 (план Free)|Use Qwen 3.8 (free plan)|Qwen 3.8 übernehmen (kostenloser Tarif)
Демо не требует ключа.|Demo mode doesn't need a key.|Der Demomodus braucht keinen Schlüssel.
Для этого провайдера сохранён ключ.|A key is saved for this provider.|Für diesen Anbieter ist ein Schlüssel gespeichert.
Ключ содержит недопустимые символы.|The key contains invalid characters.|Der Schlüssel enthält ungültige Zeichen.
Ключ ещё не сохранён.|No key saved yet.|Noch kein Schlüssel gespeichert.
Укажи ID модели|Enter a model ID|Gib eine Modell-ID ein.
Настройки не сохранились.|Could not save your settings.|Die Einstellungen konnten nicht gespeichert werden.
Провайдер сохранён.|Provider saved.|Anbieter gespeichert.
Не удалось сохранить настройки.|Could not save your settings.|Die Einstellungen konnten nicht gespeichert werden.
Удалить сохранённый ключ|Remove saved key|Gespeicherten Schlüssel entfernen
Ключ не сохранён.|No key saved.|Kein Schlüssel gespeichert.
Не удалось удалить ключ.|Could not remove the key.|Der Schlüssel konnte nicht entfernt werden.
Проверить подключение|Test connection|Verbindung prüfen
Демо работает локально.|Demo mode runs locally.|Der Demomodus läuft lokal.
Проверяю API…|Testing API…|API wird geprüft …
Модель ответила.|The model responded.|Das Modell hat geantwortet.
Не удалось прочитать ключ. Введи его заново.|Could not read the key. Enter it again.|Der Schlüssel konnte nicht gelesen werden. Gib ihn erneut ein.
РЕЗЕРВНАЯ КОПИЯ|BACKUP|SICHERUNGSKOPIE
Что входит в резервную копию|What the backup includes|Was die Sicherung enthält
Сделать резервную копию|Create a backup|Sicherung erstellen
Импортировать|Import|Importieren
Нет приложения для выбора шрифта.|No app can pick a font file.|Es ist keine App zur Schriftauswahl verfügbar.
Читаю шрифт…|Reading the font…|Schrift wird gelesen …
Шрифт не сохранился.|Could not save the font.|Die Schrift konnte nicht gespeichert werden.
Шрифт подключён.|Font loaded.|Schrift geladen.
ОФОРМЛЕНИЕ|APPEARANCE|DARSTELLUNG
Шрифт новеллы|Story font|Schrift für Novellen
Системный|System|Systemschrift
С засечками|Serif|Serifenschrift
Моноширинный|Monospace|Nichtproportional
Шрифт с устройства|Font from device|Schrift vom Gerät
Выбрать файл шрифта|Choose a font file|Schriftdatei auswählen
Размер текста|Text size|Schriftgröße
Оттенок акцента|Accent hue|Akzentfarbton
Яркость акцента|Accent brightness|Helligkeit der Akzentfarbe
Акцент|Accent|Akzent
На лестнице тихо отсчитывали шаги.|Someone was quietly counting the steps on the staircase.|Jemand zählte leise die Schritte auf der Treppe.
Размер текста: %d%%|Text size: %d%%|Schriftgröße: %d%%
Размер текста, %d процентов|Text size, %d percent|Schriftgröße, %d Prozent
Оттенок акцента: %d°|Accent hue: %d°|Akzentfarbton: %d°
Яркость акцента: %d%%|Accent brightness: %d%%|Helligkeit der Akzentfarbe: %d%%
Оттенок акцента, %d градусов|Accent hue, %d degrees|Akzentfarbton, %d Grad
Яркость акцента, %d процентов|Accent brightness, %d percent|Helligkeit der Akzentfarbe, %d Prozent
Применить оформление|Apply appearance|Darstellung anwenden
Оформление не сохранилось.|Could not save the appearance settings.|Die Darstellung konnte nicht gespeichert werden.
Оформление сохранено.|Appearance saved.|Darstellung gespeichert.
Исходный акцент и размер|Reset accent and size|Akzentfarbe und Größe zurücksetzen
АРХИВ НОВЕЛЛЫ|STORY ARCHIVE|NOVELLENARCHIV
Активный персонаж: %s|Active character: %s|Aktive Figur: %s
Карточка персонажа: %s|Character profile: %s|Figurenprofil: %s
ТЕКСТ НОВЕЛЛЫ|STORY TEXT|NOVELLENTEXT
Отправить вариант %d|Send option %d|Möglichkeit %d senden
Вставить вариант %d для правки|Insert option %d to edit|Möglichkeit %d zum Bearbeiten einfügen
Твой следующий ход|Your next move|Dein nächster Zug
Не удалось сохранить черновик|Could not save the draft|Der Entwurf konnte nicht gespeichert werden.
Отправить ход|Send move|Zug senden
Версия %d из %d|Version %d of %d|Version %d von %d
Перегенерировать|Regenerate|Neu generieren
Перегенерировать пост %d|Regenerate post %d|Abschnitt %d neu generieren
Можно хранить до 20 версий последнего поста.|You can keep up to 20 versions of the latest post.|Du kannst bis zu 20 Versionen des letzten Abschnitts behalten.
Создать ветку|Create branch|Zweig erstellen
Создать ветку после поста %d|Branch after post %d|Nach Abschnitt %d verzweigen
Редактировать пост %d|Edit post %d|Abschnitt %d bearbeiten
Предыдущая версия|Previous version|Vorherige Version
Следующая версия|Next version|Nächste Version
Версия не сохранилась.|Could not save the version.|Die Version konnte nicht gespeichert werden.
Такая версия уже есть.|That version already exists.|Diese Version gibt es bereits.
Редактировать пост|Edit post|Abschnitt bearbeiten
Твой ход|Your move|Dein Zug
Текст новеллы|Story text|Novellentext
Нужен текст|Enter some text|Gib einen Text ein.
%s · ветка|%s · branch|%s · Zweig
Ветка не сохранилась.|Could not save the branch.|Der Zweig konnte nicht gespeichert werden.
Черновик не сохранился. Ход не отправлен.|The draft wasn't saved. Your move wasn't sent.|Der Entwurf konnte nicht gespeichert werden. Dein Zug wurde nicht gesendet.
Ход не сохранился. Ответ можно повторить.|The move wasn't saved. You can try it again.|Der Zug konnte nicht gespeichert werden. Du kannst es erneut versuchen.
Редактировать персонажей|Edit characters|Figuren bearbeiten
Сеттинг и тон|Setting and tone|Welt und Erzählton
Скачать .txt|Download .txt|Als .txt herunterladen
Скачать .md|Download .md|Als .md herunterladen
Экспорт персонажей и сеттинга|Export characters and setting|Figuren und Welt exportieren
Переместить в папку|Move to folder|In Ordner verschieben
Удалить новеллу|Delete story|Novelle löschen
Акцент новеллы|Story accent color|Akzentfarbe der Novelle
Персонажи и сеттинг.txt|Characters and setting.txt|Figuren und Welt.txt
Акцент не сохранился.|Could not save the accent color.|Die Akzentfarbe konnte nicht gespeichert werden.
Этот цвет применяется только к данной новелле и её будущим веткам.|This color applies only to this story and its future branches.|Diese Farbe gilt nur für diese Novelle und ihre künftigen Zweige.
Собственный акцент|Custom accent|Eigene Akzentfarbe
Оттенок новеллы, %d градусов|Story hue, %d degrees|Farbton der Novelle, %d Grad
Яркость новеллы, %d процентов|Story brightness, %d percent|Helligkeit der Novelle, %d Prozent
Удалить новеллу?|Delete this story?|Diese Novelle löschen?
«%s» будет удалена с устройства. Это нельзя отменить. Другие новеллы, отдельные ветки, персонажи в библиотеке и сохранённые файлы останутся.|“%s” will be deleted from this device. This cannot be undone. Other stories, separate branches, library characters, and saved files will remain.|„%s“ wird von diesem Gerät gelöscht. Das lässt sich nicht rückgängig machen. Andere Novellen, eigenständige Zweige, Figuren in der Bibliothek und gespeicherte Dateien bleiben erhalten.
Не удалось удалить новеллу. Она осталась в библиотеке.|Could not delete the story. It's still in the library.|Die Novelle konnte nicht gelöscht werden. Sie ist noch in der Bibliothek.
Новелла удалена.|Story deleted.|Novelle gelöscht.
Персонажи этой новеллы|Characters in this story|Figuren dieser Novelle
Изменения применятся к следующим ходам.|The changes will apply to future moves.|Die Änderungen gelten für folgende Spielzüge.
Не удалось подготовить файл.|Could not prepare the file.|Die Datei konnte nicht vorbereitet werden.
Нет приложения для сохранения файла.|No app can save the file.|Es ist keine App zum Speichern der Datei verfügbar.
Что входит в копию?|What's included in the backup?|Was enthält die Sicherung?
В файл входят новеллы, ходы и карточки. API-ключи и настройки моделей не сохраняются. Это ручной перенос: Replay сам не отправляет файл в облако.|The file includes stories, moves, and profiles. API keys and model settings are not included. Replay does not upload the file: transfer it yourself.|Die Datei enthält Novellen, Spielzüge und Profile. API-Schlüssel und Modelleinstellungen sind nicht enthalten. Replay lädt die Datei nicht hoch: Übertrage sie selbst.
Понятно|OK|Verstanden
Копия превышает 12 МБ.|The backup exceeds 12 MB.|Die Sicherung überschreitet 12 MB.
Нет приложения для выбора файла.|No app can pick a file.|Es ist keine App zur Dateiauswahl verfügbar.
Не удалось открыть файл.|Could not open the file.|Die Datei konnte nicht geöffnet werden.
Не удалось прочитать копию Replay.|Could not read the Replay backup.|Die Replay-Sicherung konnte nicht gelesen werden.
Новых записей в копии нет.|The backup has no new records.|Die Sicherung enthält keine neuen Einträge.
Импортировать копию?|Import this backup?|Diese Sicherung importieren?
Добавятся новеллы: %d, карточки: %d. Уже существующие записи не заменяются.|Stories to add: %d. Profiles to add: %d. Existing entries are not replaced.|Neue Novellen: %d. Neue Profile: %d. Vorhandene Einträge werden nicht ersetzt.
Записи не удалось сохранить.|Could not save the entries.|Die Einträge konnten nicht gespeichert werden.
Копия импортирована.|Backup imported.|Sicherung importiert.
Читаю копию…|Reading backup…|Sicherung wird gelesen …
Файл сохранён.|File saved.|Datei gespeichert.
Не удалось записать файл.|Could not write the file.|Die Datei konnte nicht gespeichert werden.
Ошибка генерации. Повторяю один раз…|Generation failed. Retrying once…|Generierung fehlgeschlagen. Ein neuer Versuch …
Модель не ответила вовремя. Можно повторить.|The model didn't respond in time. You can try again.|Das Modell hat nicht rechtzeitig geantwortet. Du kannst es erneut versuchen.
Не удалось подключиться. Проверь интернет.|Could not connect. Check your internet connection.|Keine Verbindung. Prüfe deine Internetverbindung.
Не удалось открыть фото. Попробуй другое изображение.|Could not open the photo. Try a different image.|Das Foto konnte nicht geöffnet werden. Versuche ein anderes Bild.
Ответ модели не подошёл по формату. Можно повторить.|The model returned an unexpected format. You can try again.|Das Modell hat in einem unerwarteten Format geantwortet. Du kannst es erneut versuchen.
Не удалось выполнить запрос. Можно повторить.|Could not complete the request. You can try again.|Die Anfrage konnte nicht abgeschlossen werden. Du kannst es erneut versuchen.
Новелл: %d|Stories: %d|Novellen: %d
Родственные оттенки|Related shades|Verwandte Farbtöne
Фон|Background|Hintergrund
Родственный оттенок −20°|Related hue −20°|Verwandter Farbton −20°
Родственный оттенок +20°|Related hue +20°|Verwandter Farbton +20°
Светлый акцент|Light accent|Heller Akzent
Пишется следующий пост|Writing the next post|Der nächste Abschnitt wird geschrieben
Язык интерфейса|Interface language|App-Sprache
Язык новеллы|Story language|Sprache der Novelle
Язык генерации|Generation language|Sprache der Generierung
Форматирование текста|Text formatting|Textformatierung
Русский|Russian|Russisch
Английский|English|Englisch
Немецкий|German|Deutsch
Демо|Demo|Demo
Языки персонажа|Character languages|Sprachen der Figur
Например, русский, английский|For example, Russian, English|Zum Beispiel: Russisch, Englisch
Жирный и курсивный текст, заголовки и другие выделения. Отключение не удаляет разметку.|Show bold, italics, headings, and other styling. Turning this off keeps the original markup.|Zeigt Fettdruck, Kursivschrift, Überschriften und andere Hervorhebungen. Beim Ausschalten bleibt die ursprüngliche Auszeichnung erhalten.
ЯЗЫК ИНТЕРФЕЙСА|INTERFACE LANGUAGE|APP-SPRACHE
Язык приложения|App language|App-Sprache
Применить язык|Apply language|Sprache übernehmen
Язык не сохранился.|Could not save your language.|Die Sprache konnte nicht gespeichert werden.
Редактор текста|Story editor|Novelleneditor
Закрыть редактор?|Close the editor?|Editor schließen?
Несохранённые изменения будут потеряны.|Unsaved changes will be lost.|Nicht gespeicherte Änderungen gehen verloren.
Редактируй любые посты. Длинные разделительные линии оставляй на месте.|Edit any posts. Leave the long divider lines in place.|Bearbeite beliebige Abschnitte. Lass die langen Trennlinien unverändert.
Редактируй любые посты. Разделительные линии защищены.|Edit any posts. Divider lines are protected.|Bearbeite beliebige Abschnitte. Die Trennlinien sind geschützt.
Все посты новеллы|All story posts|Alle Abschnitte der Novelle
Проверь разделительные линии и текст.|Check the divider lines and the text.|Prüfe die Trennlinien und den Text.
ветка|branch|Zweig
Не удалось подготовить аватарку.|Could not prepare the portrait.|Das Porträt konnte nicht vorbereitet werden.
Это не поддерживаемая копия Replay.|This is not a supported Replay backup.|Dies ist keine unterstützte Replay-Sicherung.
Слишком много записей.|Too many entries.|Zu viele Einträge.
Некорректная новелла.|Invalid story.|Ungültige Novelle.
Карточка без имени.|A profile has no name.|Ein Profil hat keinen Namen.
Модель не вернула подходящую отправную точку.|The model did not return a usable opening scene.|Das Modell hat keinen verwendbaren Auftakt geliefert.
Все демо-версии исчерпаны.|No more demo versions are available.|Keine weiteren Demoversionen verfügbar.
Модель вернула прежнее вступление.|The model returned the previous opening.|Das Modell hat den bisherigen Auftakt zurückgegeben.
Нет текста.|No text was returned.|Es wurde kein Text zurückgegeben.
Модель не вынесла слова персонажа в отдельную реплику. Повтори ход.|The model didn't put the character's words on a separate line. Try the move again.|Das Modell hat die Worte der Figur nicht in eine eigene Zeile gesetzt. Versuche den Zug erneut.
Модель добавила реплику к действию без слов. Повтори ход.|The model added dialogue to a silent action. Try the move again.|Das Modell hat einer stummen Handlung einen Dialog hinzugefügt. Versuche den Zug erneut.
Модель повторила действие вместо реакции. Повтори ход.|The model repeated the action instead of showing the reaction. Try the move again.|Das Modell hat die Handlung wiederholt, statt die Reaktion zu zeigen. Versuche den Zug erneut.
В новелле пока нет ответа для перегенерации.|There's no response to regenerate yet.|Es gibt noch keine Antwort zum Neugenerieren.
Для одного хода можно хранить до 20 версий.|You can keep up to 20 versions per move.|Du kannst bis zu 20 Versionen pro Spielzug behalten.
У этого поста не сохранилось исходное действие.|This post's original move was not saved.|Der ursprüngliche Spielzug zu diesem Abschnitt ist nicht gespeichert.
Модель вернула прежнюю версию. Она не была добавлена.|The model returned an existing version. It wasn't added.|Das Modell hat eine vorhandene Version zurückgegeben. Sie wurde nicht hinzugefügt.
Новый демо-вариант не найден.|No new demo option was found.|Keine neue Demoversion gefunden.
Модель не вернула описание действия. Повтори ход, когда будешь готова.|The model did not describe the action. Try the move again when you're ready.|Das Modell hat die Handlung nicht beschrieben. Versuche den Zug erneut, wenn du so weit bist.
Модель не вернула реакцию мира. Повтори ход, когда будешь готова.|The model did not describe the world's response. Try the move again when you're ready.|Das Modell hat die Reaktion der Welt nicht beschrieben. Versuche den Zug erneut, wenn du so weit bist.
Модель вернула слишком много абзацев для одной части. Повтори ход.|The model returned too many paragraphs for one part. Try the move again.|Das Modell hat für einen Teil zu viele Absätze geliefert. Versuche den Zug erneut.
Добавь эпоху или ключевые слова о мире.|Add an era or some keywords about the world.|Füge eine Epoche oder Stichwörter zur Welt hinzu.
Модель вернула пустой сеттинг.|The model returned an empty setting.|Das Modell hat eine leere Welt zurückgegeben.
Модель не вернула анализ характера.|The model didn't return a character analysis.|Das Modell hat keine Charakteranalyse geliefert.
Проверка модели не прошла.|The model check failed.|Die Modellprüfung ist fehlgeschlagen.
Укажи модель и API-ключ в настройках.|Enter a model and API key in Settings.|Gib in den Einstellungen ein Modell und einen API-Schlüssel ein.
Неизвестный провайдер.|Unknown provider.|Unbekannter Anbieter.
Провайдер не вернул продолжение из-за ограничений модели.|The provider did not return a continuation because of model restrictions.|Der Anbieter hat aufgrund von Modellbeschränkungen keine Fortsetzung zurückgegeben.
NVIDIA не вернула корректный номер запроса.|NVIDIA did not return a valid request ID.|NVIDIA hat keine gültige Anfrage-ID zurückgegeben.
Провайдер отклонил ключ или доступ к модели.|The provider rejected the key or denied access to the model.|Der Anbieter hat den Schlüssel oder den Modellzugriff abgelehnt.
Провайдер требует оплату или доступный баланс.|The provider requires payment or sufficient account credit.|Der Anbieter verlangt eine Zahlung oder ausreichendes Guthaben.
Лимит запросов исчерпан. Попробуй позже или выбери другую модель.|The request limit was reached. Try later or choose another model.|Das Anfragelimit ist erreicht. Versuche es später erneut oder wähle ein anderes Modell.
Провайдер не нашёл эту модель или запрос.|The provider couldn't find the model or request.|Der Anbieter hat dieses Modell oder diese Anfrage nicht gefunden.
Провайдер вернул ошибку HTTP %s.|The provider returned HTTP error %s.|Der Anbieter meldet HTTP-Fehler %s.
Ответ модели слишком большой.|The model response is too large.|Die Modellantwort ist zu groß.
Превышен технический предел размера сетевого ответа. Это не ограничение слов.|The technical network response size limit was exceeded. This is not a word limit.|Die technische Größenbegrenzung der Netzwerkantwort wurde überschritten. Dies ist kein Wortlimit.
Не удалось сохранить шрифт.|Could not save the font.|Die Schrift konnte nicht gespeichert werden.
Не удалось открыть файл шрифта.|Could not open the font file.|Die Schriftdatei konnte nicht geöffnet werden.
Выбери файл шрифта .ttf, .otf или .ttc.|Choose a .ttf, .otf, or .ttc font file.|Wähle eine Schriftdatei im Format .ttf, .otf oder .ttc.
Файл шрифта больше 24 МБ.|The font file exceeds 24 MB.|Die Schriftdatei ist größer als 24 MB.
Android не смог открыть этот шрифт.|Android couldn't open this font.|Android konnte diese Schrift nicht öffnen.
Не удалось прочитать файл шрифта.|Could not read the font file.|Die Schriftdatei konnte nicht gelesen werden.
Продолжение должно содержать сцену и ровно четыре разных варианта.|The continuation must include a scene and exactly four distinct options.|Die Fortsetzung muss eine Szene und genau vier verschiedene Möglichkeiten enthalten.
Некорректный вариант ответа.|Invalid response option.|Ungültige Antwortmöglichkeit.
Укажи название и своего персонажа.|Enter a title and choose your character.|Gib einen Titel ein und wähle deine Figur.
Некорректный ход.|Invalid move.|Ungültiger Spielzug.
Нет ключа хранилища.|The key for secure storage is missing.|Der Schlüssel für den sicheren Speicher fehlt.
Ключ не сохранился.|Could not save the key.|Der Schlüssel konnte nicht gespeichert werden.
Ключ не удалён.|Could not remove the key.|Der Schlüssel konnte nicht entfernt werden.
Число постов изменилось. Не удаляй и не добавляй линии-разделители.|The number of posts changed. Don't remove or add divider lines.|Die Anzahl der Abschnitte hat sich geändert. Entferne keine Trennlinien und füge keine hinzu.
Пост %d не может быть пустым.|Post %d cannot be empty.|Abschnitt %d darf nicht leer sein.
Сохрани пустую строку по обе стороны каждой линии-разделителя.|Keep a blank line on both sides of each divider.|Lass auf beiden Seiten jeder Trennlinie eine Leerzeile.
Заметки|Notes|Notizen
Обязательная память не помещается. Запрос не будет отправлен. Увеличь окно или сократи обязательные данные.|Mandatory memory exceeds the context window. No request will be sent. Increase the window or shorten the mandatory data.|Der Pflichtkontext passt nicht in das Kontextfenster. Es wird keine Anfrage gesendet. Vergrößere das Fenster oder kürze die Pflichtdaten.
Критическая|Critical|Kritisch
Сюжетная память|Plot memory|Handlungsgedächtnis
Обычная|Ordinary|Normal
Недоступная запись|Unavailable record|Nicht verfügbarer Eintrag
Все персонажи|All characters|Alle Figuren
Только автор|Author only|Nur Autor
Новая заметка|New note|Neue Notiz
Связывай заметки с персонажами, сеттингами и новеллами. В новеллу попадает отдельная копия.|Link notes to characters, settings and stories. Each story receives its own copy.|Verknüpfe Notizen mit Figuren, Schauplätzen und Novellen. Jede Novelle erhält ihre eigene Kopie.
Здесь пока нет заметок.|No notes here yet.|Hier gibt es noch keine Notizen.
Не включена в контекст|Excluded from context|Nicht im Kontext enthalten
Кому известно|Known to|Wer weiß davon
Сюжет к посту %d|Plot through post %d|Handlung bis Abschnitt %d
Включать в контекст|Include in context|In Kontext aufnehmen
Удалить заметку?|Delete note?|Notiz löschen?
Копии заметки в новеллах останутся.|The copies in stories will remain.|Die Kopien in Novellen bleiben erhalten.
Библиотека и другие новеллы не изменятся.|The library and other stories will not change.|Bibliothek und andere Novellen bleiben unverändert.
Заметка не сохранилась.|Could not save the note.|Die Notiz konnte nicht gespeichert werden.
Нет подходящих записей.|No matching records.|Keine passenden Einträge.
Редактировать заметку|Edit note|Notiz bearbeiten
Текст заметки|Note text|Notiztext
Метки заметки|Note tags|Notizschlagwörter
Через запятую|Separated by commas|Durch Kommas getrennt
Тип заметки|Note type|Notiztyp
Критические заметки обязательны для контекста. Сюжетная память описывает уже произошедшие события.|Critical notes are mandatory context. Plot memory describes events that have already happened.|Kritische Notizen gehören zwingend zum Kontext. Das Handlungsgedächtnis beschreibt bereits geschehene Ereignisse.
Связанные персонажи|Linked characters|Verknüpfte Figuren
Связанные сеттинги|Linked settings|Verknüpfte Schauplätze
Связанные новеллы|Linked stories|Verknüpfte Novellen
Выбранные персонажи|Selected characters|Ausgewählte Figuren
Знающие персонажи|Characters who know|Eingeweihte Figuren
Изменения действуют только в этой новелле.|Changes apply only to this story.|Änderungen gelten nur für diese Novelle.
Выбери хотя бы одного знающего персонажа.|Select at least one character who knows.|Wähle mindestens eine eingeweihte Figur aus.
Проверь данные заметки.|Check the note details.|Überprüfe die Notizdaten.
Память новеллы|Story memory|Novellengedächtnis
Окно контекста|Context window|Kontextfenster
Бюджет: %d токенов, резерв ответа: %d|Budget: %d tokens, reply reserve: %d|Budget: %d Tokens, Antwortreserve: %d
Подсчёт токенов приблизительный и зависит от выбранной модели. Полная проза останется на устройстве.|Token counts are estimates and depend on the selected model. The complete prose remains on the device.|Die Tokenzahl ist geschätzt und hängt vom Modell ab. Der vollständige Text bleibt auf dem Gerät.
Предпросмотр контекста|Context preview|Kontextvorschau
Настроить бюджет|Set budget|Budget einstellen
Предложение создаётся только по нажатию. Перед применением его можно проверить и отредактировать.|A suggestion is generated only when requested. Review and edit before applying.|Ein Vorschlag wird nur auf Anforderung erstellt. Vor der Übernahme kannst du ihn prüfen und bearbeiten.
Предложить обновление сюжетной памяти|Suggest plot memory update|Aktualisierung des Handlungsgedächtnisses vorschlagen
Можно сохранить краткое описание последних событий, чтобы освободить контекст.|Save a brief account of recent events to free context space.|Speichere eine kurze Zusammenfassung der letzten Ereignisse, um Kontextplatz freizugeben.
Подтянуть заметки|Pull linked notes|Verknüpfte Notizen übernehmen
Новых связанных заметок нет.|No new linked notes.|Keine neuen verknüpften Notizen.
Вернуться к новелле|Return to story|Zur Novelle zurück
Нет новых заметок в библиотеке.|No new notes in the library.|Keine neuen Notizen in der Bibliothek.
Выбрать заметку|Choose note|Notiz auswählen
Заметка уже добавлена.|The note is already attached.|Die Notiz wurde bereits hinzugefügt.
Резерв ответа|Reply reserve|Antwortreserve
Укажи целое число.|Enter a whole number.|Gib eine ganze Zahl ein.
Окно должно быть от 2048 до 131072.|The window must be between 2048 and 131072.|Das Fenster muss zwischen 2048 und 131072 liegen.
Резерв должен быть от 256 до 8192 и не больше половины окна.|The reserve must be between 256 and 8192, and no more than half the window.|Die Reserve muss zwischen 256 und 8192 liegen und darf höchstens die Hälfte des Fensters betragen.
В контексте ≈ %d из %d токенов; резерв ответа %d.|Context ≈ %d of %d tokens; reply reserve %d.|Kontext ≈ %d von %d Tokens; Antwortreserve %d.
Вход ≈ %d токенов + резерв %d из %d.|Input ≈ %d tokens + reserve %d of %d.|Eingabe ≈ %d Tokens + Reserve %d von %d.
Включённые заметки|Included notes|Einbezogene Notizen
Постов в контексте: %d.|Posts in context: %d.|Beiträge im Kontext: %d.
Обязательные данные ≈ %d токенов.|Mandatory data ≈ %d tokens.|Pflichtdaten ≈ %d Tokens.
Исключено заметок: %d, ранних постов: %d.|Excluded notes: %d, earlier posts: %d.|Ausgelassene Notizen: %d, frühere Abschnitte: %d.
Данные, выбранные для следующего запроса:|Data selected for the next request:|Für die nächste Anfrage ausgewählte Daten:
Готовлю сюжетную память…|Preparing plot memory…|Handlungsgedächtnis wird erstellt…
Предложение сюжетной памяти|Plot memory suggestion|Vorschlag für das Handlungsgedächtnis
Прочитай и при необходимости исправь текст. Без подтверждения память не изменится.|Read and correct the text if needed. Memory will not change without confirmation.|Lies den Text und korrigiere ihn bei Bedarf. Ohne Bestätigung bleibt das Gedächtnis unverändert.
Отклонить|Reject|Ablehnen
Принять|Accept|Übernehmen
В файл входят новеллы, ходы, карточки и заметки. API-ключи и настройки моделей не сохраняются. Это ручной перенос: Replay сам не отправляет файл в облако. Файл не зашифрован.|The file contains stories, turns, profiles and notes. API keys and model settings are not included. Transfer is manual; Replay never uploads this file to the cloud. The file is not encrypted.|Die Datei enthält Novellen, Spielzüge, Karten und Notizen. API-Schlüssel und Modelleinstellungen werden nicht gespeichert. Die Übertragung erfolgt manuell; Replay lädt die Datei nicht in die Cloud. Die Datei ist nicht verschlüsselt.
Сохранить резервную копию?|Save backup?|Sicherung speichern?
Резервная копия — незашифрованный JSON с новеллами, персонажами, изображениями и заметками, включая авторские. Ключи и сеансы не входят в неё. Выбирай только доверенное место хранения.|A backup is unencrypted JSON containing novels, characters, images and notes, including author-only notes. Keys and sessions are not included. Choose only a trusted storage location.|Eine Sicherung ist unverschlüsseltes JSON mit Romanen, Figuren, Bildern und Notizen, einschließlich Autorennotizen. Schlüssel und Sitzungen sind nicht enthalten. Wähle nur einen vertrauenswürdigen Speicherort.
Добавятся новеллы: %d, карточки: %d, заметки: %d. Уже существующие записи не заменяются.|Stories to add: %d, profiles: %d, notes: %d. Existing records will not be overwritten.|Neue Novellen: %d, Karten: %d, Notizen: %d. Bestehende Einträge werden nicht ersetzt.
07 / ПАМЯТЬ|07 / MEMORY|07 / GEDÄCHTNIS
Связанные заметки из библиотеки будут добавлены автоматически.|Linked library notes will be attached automatically.|Verknüpfte Bibliotheksnotizen werden automatisch hinzugefügt.
Обязательный контекст не помещается. Увеличь окно контекста или сократи вводные и резерв ответа.|Mandatory context does not fit. Increase the window or shorten the input and reply reserve.|Der Pflichtkontext passt nicht. Vergrößere das Fenster oder kürze die Eingaben und Antwortreserve.
""";
    private static final String PROVIDER_SOURCE = """
API-ключи|API keys|API-Schlüssel
Вернуться к настройкам|Back to Settings|Zurück zu den Einstellungen
ПОДКЛЮЧЕНИЕ ПРОВАЙДЕРА|CONNECT A PROVIDER|ANBIETER VERBINDEN
Если провайдер использует API-ключ: открой официальный сайт, создай ключ, скопируй его и вернись в Replay. Укажи ID доступной модели, вставь ключ и нажми «Сохранить».|For providers that use an API key: open the official site, create and copy a key, then return to Replay. Enter an available model ID, paste the key and tap Save.|Für Anbieter mit API-Schlüssel: Öffne die offizielle Website, erstelle und kopiere einen Schlüssel, und kehre zu Replay zurück. Gib eine verfügbare Modell-ID ein, füge den Schlüssel ein und tippe auf Speichern.
Не отправляй ключ в чат и не показывай его на скриншотах. При утечке отзови ключ на сайте провайдера и создай новый.|Do not send your key in chat or show it in screenshots. If it leaks, revoke it on the provider's site and create a new one.|Sende den Schlüssel nicht im Chat und zeige ihn nicht auf Screenshots. Wenn er offengelegt wurde, widerrufe ihn beim Anbieter und erstelle einen neuen.
Лимиты, цены и модели меняются. Перепроверь свой тариф, прежде чем отправлять запросы. «Проверить подключение» отправляет запрос и может расходовать квоту.|Limits, prices and models can change. Check your plan before sending requests. Test connection sends a request and may use your quota.|Limits, Preise und Modelle können sich ändern. Prüfe deinen Tarif vor Anfragen. Verbindung testen sendet eine Anfrage und kann dein Kontingent verbrauchen.
ID модели по умолчанию: %s|Default model ID: %s|Standard-Modell-ID: %s
Открыть официальный сайт|Open official site|Offizielle Website öffnen
Демо работает на устройстве с подготовленными ответами. Ключ, регистрация и сеть не нужны.|Demo runs on the device with prepared responses. No key, account or network is needed.|Demo läuft auf deinem Gerät mit vorbereiteten Antworten. Kein Schlüssel, Konto oder Netzwerk nötig.
Ключ не нужен. Выбери ChatGPT в настройках модели, продолжи вход через системный браузер и разреши использование плана. Затем загрузи доступные модели и выбери одну. Учитывается допустимое использование твоего плана или кредитов ChatGPT, а не отдельный API-биллинг.|No key is needed. Select ChatGPT in model settings, sign in through the system browser and allow plan usage. Then load available models and choose one. Eligible usage draws on your ChatGPT plan or credits, not separate API billing.|Kein Schlüssel nötig. Wähle ChatGPT in den Modelleinstellungen, melde dich im Systembrowser an und erlaube die Tarifnutzung. Lade dann die verfügbaren Modelle und wähle eines aus. Berechtigte Nutzung erfolgt über deinen ChatGPT-Tarif oder deine Credits, nicht über separate API-Abrechnung.
Войди в GroqCloud Console, выбери проект, открой API Keys и создай ключ. Проверь доступные модели и лимиты своего аккаунта.|Sign in to GroqCloud Console, choose a project, open API Keys and create a key. Check your account's available models and limits.|Melde dich in der GroqCloud Console an, wähle ein Projekt, öffne API Keys und erstelle einen Schlüssel. Prüfe die verfügbaren Modelle und Limits deines Kontos.
Войди в OpenRouter, открой Keys и создай ключ с понятным именем. При необходимости задай лимит расходов. Для бесплатного доступа выбирай openrouter/free или доступную модель с суффиксом :free.|Sign in to OpenRouter, open Keys and create a clearly named key. Set a spending limit if needed. For free access, choose openrouter/free or an available model ending in :free.|Melde dich bei OpenRouter an, öffne Keys und erstelle einen eindeutig benannten Schlüssel. Lege bei Bedarf ein Ausgabenlimit fest. Für kostenlosen Zugang wähle openrouter/free oder ein verfügbares Modell mit der Endung :free.
Войди в Google AI Studio. Открой API Keys, выбери или создай проект и нажми Create API key. Убедись, что выбранная модель доступна в этом проекте; проверь квоты и настройки оплаты.|Sign in to Google AI Studio. Open API Keys, select or create a project and choose Create API key. Make sure the model is available for that project; check quotas and billing settings.|Melde dich in Google AI Studio an. Öffne API Keys, wähle oder erstelle ein Projekt und klicke auf Create API key. Prüfe, ob das Modell für dieses Projekt verfügbar ist, sowie Kontingente und Abrechnung.
Войди в NVIDIA API Catalog, открой доступную серверную модель и нажми Get API Key. Доступ и пробные квоты зависят от аккаунта и модели.|Sign in to the NVIDIA API Catalog, open an available hosted model and choose Get API Key. Access and trial quotas depend on your account and model.|Melde dich im NVIDIA API Catalog an, öffne ein verfügbares gehostetes Modell und klicke auf Get API Key. Zugang und Testkontingente hängen vom Konto und Modell ab.
Войди в международную консоль SiliconFlow, открой API Keys и нажми Create API Key. Проверь доступность модели, баланс и тариф. Пробные кредиты не являются постоянным бесплатным доступом.|Sign in to the international SiliconFlow console, open API Keys and choose Create API Key. Check model availability, balance and pricing. Trial credits are not permanent free access.|Melde dich in der internationalen SiliconFlow-Konsole an, öffne API Keys und klicke auf Create API Key. Prüfe Modellverfügbarkeit, Guthaben und Preise. Testguthaben bedeutet keinen dauerhaft kostenlosen Zugang.
Войди на платформу DeepSeek API, открой API Keys и создай ключ. Прямой API тарифицируется отдельно от сайта и приложения DeepSeek; проверь баланс и стоимость.|Sign in to the DeepSeek API platform, open API Keys and create a key. The direct API is billed separately from the DeepSeek website and app; check your balance and pricing.|Melde dich auf der DeepSeek-API-Plattform an, öffne API Keys und erstelle einen Schlüssel. Die direkte API wird separat von Website und App abgerechnet; prüfe Guthaben und Preise.
Войди в Kimi API Platform, открой API Keys в консоли и создай ключ. Проверь доступные модели и биллинг API отдельно от чата Kimi.|Sign in to Kimi API Platform, open API Keys in the console and create a key. Check available models and API billing separately from Kimi chat.|Melde dich auf der Kimi API Platform an, öffne API Keys in der Konsole und erstelle einen Schlüssel. Prüfe verfügbare Modelle und API-Abrechnung separat vom Kimi-Chat.
Войди в Qwen Cloud и выбери регион Singapore. В API Keys создай ключ Pay-As-You-Go для этого региона; Token Plan использует другой адрес и не поддерживается Replay. Проверь модель, квоту и расходы.|Sign in to Qwen Cloud and select the Singapore region. In API Keys create a Pay-As-You-Go key for this region; Token Plan uses a different endpoint and isn't supported by Replay. Check models, quotas and costs.|Melde dich bei Qwen Cloud an und wähle die Region Singapur. Erstelle unter API Keys einen Pay-As-You-Go-Schlüssel für diese Region; Token Plan nutzt einen anderen Endpunkt und wird von Replay nicht unterstützt. Prüfe Modelle, Kontingent und Kosten.
Ты используешь план ChatGPT|You're using your ChatGPT plan|Du nutzt deinen ChatGPT-Tarif
Допустимые запросы в Replay используют лимиты твоего плана или кредиты ChatGPT. Управлять использованием можно в настройках ChatGPT.|Eligible requests in Replay use your ChatGPT plan limits or credits. You can manage usage in ChatGPT settings.|Berechtigte Anfragen in Replay nutzen die Limits deines ChatGPT-Tarifs oder deine Credits. Die Nutzung kannst du in den ChatGPT-Einstellungen verwalten.
Управление использованием|Manage usage|Nutzung verwalten
Лимит ChatGPT исчерпан|ChatGPT usage limit reached|ChatGPT-Nutzungslimit erreicht
Проверь лимит плана или лимит Replay в настройках ChatGPT. Запрос не будет автоматически повторён или отправлен другому провайдеру.|Review your plan or Replay's limit in ChatGPT settings. Your request won't be automatically retried or sent to another provider.|Prüfe dein Tariflimit oder das Replay-Limit in den ChatGPT-Einstellungen. Deine Anfrage wird nicht automatisch wiederholt oder an einen anderen Anbieter gesendet.
Заверши вход в браузере и вернись в Replay.|Finish signing in in your browser and return to Replay.|Schließe die Anmeldung im Browser ab und kehre zu Replay zurück.
Разрешение на использование плана ChatGPT не предоставлено.|ChatGPT plan usage permission was not granted.|Die Erlaubnis zur Nutzung des ChatGPT-Tarifs wurde nicht erteilt.
ИСПОЛЬЗОВАНИЕ ПЛАНА CHATGPT|CHATGPT PLAN USAGE|CHATGPT-TARIFNUTZUNG
Войди через системный браузер, чтобы использовать допустимые запросы на своём плане или балансе кредитов ChatGPT. Replay не запрашивает пароль или API-ключ ChatGPT.|Sign in through the system browser to use eligible requests from your ChatGPT plan or credit balance. Replay does not ask for your ChatGPT password or API key.|Melde dich im Systembrowser an, um berechtigte Anfragen über deinen ChatGPT-Tarif oder dein Credit-Guthaben zu nutzen. Replay fragt nicht nach deinem ChatGPT-Passwort oder API-Schlüssel.
Аккаунт ChatGPT: %s|ChatGPT account: %s|ChatGPT-Konto: %s
План ChatGPT разрешён.|ChatGPT plan usage is enabled.|Die ChatGPT-Tarifnutzung ist freigegeben.
В режиме ChatGPT резерв ответа помогает оценить контекст, но не ограничивает длину ответа или расход плана.|In ChatGPT mode, the reply reserve estimates context but does not cap response length or plan usage.|Im ChatGPT-Modus dient die Antwortreserve zur Kontextschätzung, begrenzt aber weder Antwortlänge noch Tarifnutzung.
План ChatGPT не подключён.|ChatGPT plan is not connected.|Der ChatGPT-Tarif ist nicht verbunden.
Запросы отправляются в OpenAI, а не исполняются локально на телефоне. История остаётся в Replay, но нужные для генерации данные передаются модели.|Requests are sent to OpenAI, not run locally on the phone. Your story remains in Replay, but the data needed for generation is sent to the model.|Anfragen werden an OpenAI gesendet und nicht lokal auf dem Telefon ausgeführt. Deine Geschichte bleibt in Replay, aber die zur Generierung nötigen Daten werden an das Modell gesendet.
Выбери модель ChatGPT|Choose a ChatGPT model|ChatGPT-Modell auswählen
Нет доступных моделей ChatGPT.|No ChatGPT models are available.|Keine ChatGPT-Modelle verfügbar.
Выбранная модель: %s|Selected model: %s|Ausgewähltes Modell: %s
Загрузить доступные модели|Load available models|Verfügbare Modelle laden
Загружаю модели ChatGPT…|Loading ChatGPT models…|ChatGPT-Modelle werden geladen…
Продолжить с ChatGPT|Continue with ChatGPT|Mit ChatGPT fortfahren
Выбрать аккаунт ChatGPT|Choose a ChatGPT account|ChatGPT-Konto auswählen
Без разрешения плана|Plan usage not granted|Tarifnutzung nicht erlaubt
Переключаю аккаунт…|Switching account…|Konto wird gewechselt…
Добавить другой аккаунт ChatGPT|Add another ChatGPT account|Weiteres ChatGPT-Konto hinzufügen
Выйти из ChatGPT|Sign out of ChatGPT|Von ChatGPT abmelden
Выйти из ChatGPT?|Sign out of ChatGPT?|Von ChatGPT abmelden?
Сеанс Replay отключится; история и ключи других провайдеров сохранятся.|The Replay session will disconnect; stories and other providers' keys are kept.|Die Replay-Sitzung wird getrennt; Geschichten und Schlüssel anderer Anbieter bleiben erhalten.
Выйти|Sign out|Abmelden
Отключаю ChatGPT…|Disconnecting ChatGPT…|ChatGPT wird getrennt…
Сеанс ChatGPT отключён.|ChatGPT session disconnected.|ChatGPT-Sitzung getrennt.
Сеанс удалён на устройстве. Проверь разрешения в ChatGPT.|Session removed from this device. Review your permissions in ChatGPT.|Sitzung auf diesem Gerät entfernt. Prüfe deine Berechtigungen in ChatGPT.
Подключи план ChatGPT в настройках.|Connect your ChatGPT plan in Settings.|Verbinde deinen ChatGPT-Tarif in den Einstellungen.
Выбери доступную модель ChatGPT в настройках.|Choose an available ChatGPT model in Settings.|Wähle ein verfügbares ChatGPT-Modell in den Einstellungen.
Провайдер модели|Model provider|Modellanbieter
Как получить API-ключи|How to get API keys|So erhältst du API-Schlüssel
Используется план ChatGPT|Using ChatGPT plan|ChatGPT-Tarif wird genutzt
В конец чата|Scroll to chat end|Zum Chatende
В начало чата|Scroll to chat start|Zum Chatanfang
Войди в ChatGPT заново.|Sign in to ChatGPT again.|Melde dich erneut bei ChatGPT an.
Вход в ChatGPT отменён.|ChatGPT sign-in cancelled.|ChatGPT-Anmeldung abgebrochen.
Не удалось подтвердить вход в ChatGPT.|Could not validate ChatGPT sign-in.|Die ChatGPT-Anmeldung konnte nicht bestätigt werden.
Не удалось сохранить сеанс ChatGPT.|Could not save your ChatGPT session.|Die ChatGPT-Sitzung konnte nicht gespeichert werden.
Генерация ответа…|Generating response…|Antwort wird generiert…
Не удалось запустить фоновую генерацию. Открой Replay и повтори ход.|Could not start background generation. Open Replay and retry the move.|Hintergrundgenerierung konnte nicht gestartet werden. Öffne Replay und wiederhole den Zug.
Ошибка ChatGPT|ChatGPT error|ChatGPT-Fehler
Не удалось прочитать поток ChatGPT.|Could not read the ChatGPT stream.|Der ChatGPT-Stream konnte nicht gelesen werden.
ChatGPT завершил запрос без текста.|ChatGPT completed the request without text.|ChatGPT hat die Anfrage ohne Text abgeschlossen.
Модель не предоставила ответ.|The model did not provide an answer.|Das Modell hat keine Antwort geliefert.
Поток ChatGPT не завершился вовремя.|The ChatGPT stream did not finish in time.|Der ChatGPT-Stream wurde nicht rechtzeitig abgeschlossen.
ChatGPT сообщил, что генерация не завершена.|ChatGPT reported that generation did not complete.|ChatGPT meldete, dass die Generierung nicht abgeschlossen wurde.
Модель ответила, но не вернула корректный JSON новеллы.|The model replied but did not return valid novel JSON.|Das Modell antwortete, lieferte aber kein gültiges Roman-JSON.
Поток ChatGPT оборвался до завершения.|The ChatGPT stream ended before completion.|Der ChatGPT-Stream brach vor dem Abschluss ab.
Ответ ChatGPT не завершён или не подошёл по формату.|The ChatGPT response was incomplete or in an unexpected format.|Die ChatGPT-Antwort war unvollständig oder hatte ein unerwartetes Format.
Не удалось выполнить запрос ChatGPT. Проверь подключение и разрешения.|The ChatGPT request failed. Check your connection and permissions.|Die ChatGPT-Anfrage ist fehlgeschlagen. Prüfe Verbindung und Berechtigungen.
Проверь доступность моделей и лимиты на своём аккаунте Groq.|Check model availability and limits in your Groq account.|Prüfe Modellverfügbarkeit und Limits in deinem Groq-Konto.
Проверь баланс, тариф и доступные кредиты SiliconFlow. Пробная квота может меняться.|Check your SiliconFlow balance, pricing and available credits. Trial quotas can change.|Prüfe Guthaben, Preise und verfügbare SiliconFlow-Credits. Testkontingente können sich ändern.
Нужен ключ Pay-As-You-Go региона Singapore. Проверь квоту и расходы до использования.|Use a Pay-As-You-Go key for the Singapore region. Check quotas and costs before use.|Nutze einen Pay-As-You-Go-Schlüssel für die Region Singapur. Prüfe Kontingente und Kosten vor der Nutzung.
Проверь разрешение на использование плана ChatGPT в настройках Replay и подключи его заново.|Review your ChatGPT plan usage permission in Replay Settings and reconnect it.|Prüfe die ChatGPT-Tarifberechtigung in den Replay-Einstellungen und stelle die Verbindung erneut her.
Использование плана ChatGPT недоступно для этого аккаунта или рабочего пространства.|ChatGPT plan usage isn't available for this account or workspace.|Die ChatGPT-Tarifnutzung ist für dieses Konto oder diesen Arbeitsbereich nicht verfügbar.
Использование плана ChatGPT временно недоступно. Попробуй позже.|ChatGPT plan usage is temporarily unavailable. Try again later.|Die ChatGPT-Tarifnutzung ist vorübergehend nicht verfügbar. Versuche es später erneut.
Обновление сеанса ChatGPT ещё не завершено. Попробуй позже.|The ChatGPT session refresh isn't ready yet. Try again later.|Die Aktualisierung der ChatGPT-Sitzung ist noch nicht abgeschlossen. Versuche es später erneut.
Эта возможность ChatGPT недоступна для Replay. Проверь выбранную модель.|This ChatGPT capability isn't available in Replay. Check the selected model.|Diese ChatGPT-Funktion ist in Replay nicht verfügbar. Prüfe das ausgewählte Modell.
Этот маршрут ChatGPT не поддерживается. Проверь версию Replay.|This ChatGPT route is not supported. Check your Replay version.|Dieser ChatGPT-Endpunkt wird nicht unterstützt. Prüfe deine Replay-Version.
Проверь выбранный аккаунт и разрешения ChatGPT.|Check the selected ChatGPT account and permissions.|Prüfe das ausgewählte ChatGPT-Konto und die Berechtigungen.
Дождись завершения текущего запроса ChatGPT и повтори позже.|Wait for the current ChatGPT request to finish and try again later.|Warte, bis die aktuelle ChatGPT-Anfrage abgeschlossen ist, und versuche es später erneut.
Replay хранит отдельный список ключей каждого провайдера на этом устройстве. Новый ключ добавляется только после сохранения. Чтобы снова использовать старый, выбери его и сохрани настройки.|Replay keeps a separate key list for each provider on this device. A new key is added only when you save. To use an older key again, select it and save your settings.|Replay speichert für jeden Anbieter eine eigene Schlüsselliste auf diesem Gerät. Ein neuer Schlüssel wird erst beim Speichern hinzugefügt. Um einen älteren zu verwenden, wähle ihn aus und speichere die Einstellungen.
Ключ %d: %s|Key %d: %s|Schlüssel %d: %s
СОХРАНЁННЫЕ КЛЮЧИ|SAVED KEYS|GESPEICHERTE SCHLÜSSEL
Не удалось прочитать защищённое хранилище ключей. Данные не изменены.|Could not read the protected key vault. Your data has not been changed.|Der geschützte Schlüsselspeicher konnte nicht gelesen werden. Deine Daten wurden nicht geändert.
Не удалось расшифровать старый ключ. Он оставлен без изменений; можешь добавить новый.|Could not decrypt the old key. It is unchanged; you can add a new one.|Der alte Schlüssel konnte nicht entschlüsselt werden. Er bleibt unverändert; du kannst einen neuen hinzufügen.
Сохранено ключей: %d|Saved keys: %d|Gespeicherte Schlüssel: %d
Без выбранного ключа|No key selected|Kein Schlüssel ausgewählt
Активный ключ|Active key|Aktiver Schlüssel
Сохранённые API-ключи|Saved API keys|Gespeicherte API-Schlüssel
Удалить выбранный ключ|Delete selected key|Ausgewählten Schlüssel löschen
Выбери ключ для удаления.|Select a key to delete.|Wähle einen Schlüssel zum Löschen.
Удалить ключ?|Delete key?|Schlüssel löschen?
Удаляется только этот ключ из Replay. На сайте провайдера он не отзывается.|Only this key is deleted from Replay. It is not revoked at the provider.|Nur dieser Schlüssel wird aus Replay gelöscht. Beim Anbieter wird er nicht widerrufen.
Ключ удалён.|Key deleted.|Schlüssel gelöscht.
Если введён новый ключ, при сохранении он будет добавлен и выбран. Иначе сохранится выбранный ключ.|If you entered a new key, saving will add and select it. Otherwise the selected key is saved.|Wenn du einen neuen Schlüssel eingegeben hast, wird er beim Speichern hinzugefügt und ausgewählt. Andernfalls wird der ausgewählte Schlüssel gespeichert.
Выбери сохранённый ключ или введи новый.|Select a saved key or enter a new one.|Wähle einen gespeicherten Schlüssel oder gib einen neuen ein.
""";
}
