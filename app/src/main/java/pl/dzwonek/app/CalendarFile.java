package pl.dzwonek.app;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class CalendarFile {
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT)
            .withZone(ZoneOffset.UTC);

    static byte[] create(SchoolSession.Event event) {
        var text = new StringBuilder();
        line(text, "BEGIN:VCALENDAR");
        line(text, "VERSION:2.0");
        line(text, "PRODID:-//kripusek//Dzwonek//PL");
        line(text, "BEGIN:VEVENT");
        line(text, "UID:" + event.tag() + "@dzwonek");
        line(text, "DTSTAMP:" + UTC.format(Instant.now()));
        if (event.time() == null) {
            line(text, "DTSTART;VALUE=DATE:" + DATE.format(event.date()));
            line(text, "DTEND;VALUE=DATE:" + DATE.format(event.date().plusDays(1)));
        } else {
            var start = event.date().atTime(event.time()).atZone(SynergiaClient.POLAND).toInstant();
            line(text, "DTSTART:" + UTC.format(start));
            line(text, "DTEND:" + UTC.format(start.plusSeconds(45 * 60)));
        }
        line(text, "SUMMARY:" + escape(event.title()));
        if (!event.subject().isEmpty()) line(text, "DESCRIPTION:" + escape(event.subject()));
        line(text, "END:VEVENT");
        line(text, "END:VCALENDAR");
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\r\n", "\\n").replace("\r", "\\n").replace("\n", "\\n")
                .replace(";", "\\;").replace(",", "\\,");
    }

    private static void line(StringBuilder output, String value) {
        int bytes = 0;
        for (int index = 0; index < value.length();) {
            int point = value.codePointAt(index);
            index += Character.charCount(point);
            String part = new String(Character.toChars(point));
            int size = part.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > 75) {
                output.append("\r\n ");
                bytes = 1;
            }
            output.append(part);
            bytes += size;
        }
        output.append("\r\n");
    }

    private CalendarFile() {}
}
