package pl.dzwonek.app;

import android.text.Html;
import android.util.Base64;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

final class SynergiaClient {
    static final String SYNERGIA = "synergia.librus.pl";
    static final String MESSAGES = "wiadomosci.librus.pl";
    static final String PORTAL = "https://portal.librus.pl/rodzina";
    static final String WEB_MESSAGES = "https://" + SYNERGIA + "/wiadomosci3";
    static final ZoneId POLAND = ZoneId.of("Europe/Warsaw");
    private static final String API = "https://" + SYNERGIA + "/gateway/api/2.0/";
    private static final String MAIL = "https://" + MESSAGES + "/api/";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().followRedirects(false)
            .followSslRedirects(false).connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS).callTimeout(16, TimeUnit.SECONDS).build();
    private static final OkHttpClient FILE_HTTP = HTTP.newBuilder().callTimeout(3, TimeUnit.MINUTES).build();

    record Result(int status, String text) {}
    private record Lookup(long readAt, JSONArray rows) {}
    static final class SignInRequired extends IOException {}
    static final class SectionUnavailable extends IOException {}
    private final Map<String, Lookup> lookups = new HashMap<>();
    private final CookieManager cookies;
    private String principal = "";
    private long messagesSessionAt;
    private JSONObject gradingSystem;

    SynergiaClient(CookieManager cookies) { this.cookies = cookies; }

    static boolean trustedHost(String host) {
        return host != null && (host.equals(SYNERGIA) || host.equals(MESSAGES)
                || host.equals("api.librus.pl") || host.equals("portal.librus.pl")
                || host.equals("konto.librus.pl") || host.equals("rodzina.librus.pl"));
    }

    static void saveAttachment(CookieManager cookies, String address, android.content.ContentResolver resolver, android.net.Uri target) throws IOException {
        HttpUrl url = HttpUrl.parse(address);
        if (!"content".equals(target.getScheme())) throw new IOException("Invalid target");
        for (int hop = 0; hop < 6; hop++) {
            var request = authenticatedRequest(cookies, url);
            try (var response = FILE_HTTP.newCall(request.build()).execute()) {
                String next = response.header("Location");
                if (response.isRedirect() && next != null) {
                    url = url.resolve(next);
                    continue;
                }
                var body = response.body();
                if (!response.isSuccessful() || body == null || (body.contentType() != null
                        && body.contentType().subtype().equalsIgnoreCase("html") && response.header("Content-Disposition") == null)) {
                    throw new IOException("Attachment unavailable");
                }
                try (var input = body.byteStream(); var output = resolver.openOutputStream(target, "wt")) {
                    if (output == null) throw new IOException("Destination unavailable");
                    byte[] buffer = new byte[64 * 1024];
                    int size;
                    while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
                }
                return;
            }
        }
        throw new IOException("Too many redirects");
    }

    private static Request.Builder authenticatedRequest(CookieManager cookies, HttpUrl url) throws IOException {
        if (url == null || !url.isHttps() || url.port() != 443 || !trustedHost(url.host())
                || !url.username().isEmpty() || !url.password().isEmpty()) throw new IOException("Invalid address");
        var request = new Request.Builder().url(url).get();
        String cookie = cookies.getCookie(url.toString());
        if (cookie != null && !cookie.isBlank()) request.header("Cookie", cookie);
        return request;
    }

    private Result get(String address, boolean follow) throws IOException {
        HttpUrl url = HttpUrl.parse(address);
        for (int hop = 0; hop < 6; hop++) {
            var request = authenticatedRequest(cookies, url)
                    .header("Accept", "application/json, text/html;q=0.8");
            try (var response = HTTP.newCall(request.build()).execute()) {
                for (String value : response.headers("Set-Cookie")) cookies.setCookie(url.toString(), value);
                String next = response.header("Location");
                if (follow && response.isRedirect() && next != null) {
                    url = url.resolve(next);
                    continue;
                }
                var content = response.body();
                if (content == null) return new Result(response.code(), "");
                try (var input = content.byteStream(); var output = new ByteArrayOutputStream()) {
                    byte[] bytes = new byte[8192];
                    int n;
                    while ((n = input.read(bytes)) != -1) {
                        if (output.size() + n > 3_000_000) throw new IOException("Response too large");
                        output.write(bytes, 0, n);
                    }
                    return new Result(response.code(), output.toString(StandardCharsets.UTF_8.name()));
                }
            }
        }
        throw new IOException("Too many redirects");
    }

    private Object json(Result response) throws Exception {
        if (response.status() == 401 && !response.text().contains("Insufficient scopes")) throw new SignInRequired();
        if (response.status() == 403 || response.status() == 404 || response.status() == 401) throw new SectionUnavailable();
        if (response.status() >= 300 && response.status() < 400) throw new SignInRequired();
        if (response.status() != 200) throw new IOException("Unexpected response code");
        return new JSONTokener(response.text()).nextValue();
    }

    private JSONObject object(Result response) throws Exception {
        if (json(response) instanceof JSONObject data) return data;
        throw new IOException("Expected JSON object");
    }

    private JSONArray array(String path, String key) throws Exception {
        JSONObject body = object(get(API + path, false));
        JSONArray rows = body.optJSONArray(key);
        if (rows == null) throw new IOException("Missing resource");
        return rows;
    }

    synchronized JSONObject identity() throws Exception {
        JSONObject response;
        try {
            response = object(get(API + "Me", false));
        } catch (SignInRequired expired) {
            Result refreshed = get("https://" + SYNERGIA + "/refreshToken", false);
            if (refreshed.status() != 200) throw expired;
            response = object(get(API + "Me", false));
        }
        JSONObject me = response.optJSONObject("Me");
        if (me == null || me.optJSONObject("User") == null) throw new SignInRequired();
        JSONObject user = me.getJSONObject("User");
        String id = value(user, "Id");
        if (id.isEmpty()) id = value(me.optJSONObject("Account"), "UserId");
        if (id.isEmpty()) throw new IOException("Missing student ID");
        if (!id.equals(principal)) reset();
        principal = id;
        return new JSONObject().put("id", id).put("name", person(user, "FirstName", "LastName"));
    }

    synchronized void reset() {
        principal = "";
        lookups.clear();
        messagesSessionAt = 0;
        gradingSystem = null;
    }

    private JSONArray lookup(String path, String key) {
        long now = System.currentTimeMillis();
        Lookup prior = lookups.get(path);
        if (prior != null && now - prior.readAt() < TimeUnit.HOURS.toMillis(6)) return prior.rows();
        try {
            JSONArray rows = array(path, key);
            lookups.put(path, new Lookup(now, rows));
            return rows;
        } catch (Exception ignored) {
            return prior == null ? new JSONArray() : prior.rows();
        }
    }

    private static Map<String, JSONObject> index(JSONArray rows) {
        var map = new HashMap<String, JSONObject>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            String id = value(row, "Id");
            if (!id.isEmpty()) map.put(id, row);
        }
        return map;
    }

    synchronized JSONObject dashboard(JSONObject previous) throws Exception {
        JSONObject student = identity();
        if (previous == null || !value(previous.optJSONObject("student"), "id").equals(value(student, "id"))) {
            previous = new JSONObject();
        }
        JSONObject data = new JSONObject().put("student", student).put("syncedAt", System.currentTimeMillis());
        JSONObject health = new JSONObject();
        data.put("health", health);
        var subjects = index(lookup("Subjects", "Subjects"));
        var users = index(lookup("Users", "Users"));
        var rooms = index(lookup("Classrooms", "Classrooms"));
        LocalDate monday = LocalDate.now(POLAND).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        final JSONObject old = previous;
        section(data, old, health, "lessons", () -> {
            var days = new JSONObject();
            readWeek(monday, subjects, users, rooms, days);
            try { readWeek(monday.plusWeeks(1), subjects, users, rooms, days); }
            catch (Exception ignored) { /* Next week may not have been published yet. */ }
            return days;
        });
        section(data, old, health, "grades", () -> grades(subjects, users));
        section(data, old, health, "gradingSystem", this::gradingSystem);
        section(data, old, health, "events", () -> events(subjects));
        section(data, old, health, "homework", () -> homework(subjects, users));
        section(data, old, health, "attendance", () -> attendance(subjects));
        section(data, old, health, "notes", () -> notes(users));
        section(data, old, health, "mail", this::mail);
        section(data, old, health, "notices", this::notices);
        section(data, old, health, "lucky", () -> {
            var lucky = object(get(API + "LuckyNumbers", false)).optJSONObject("LuckyNumber");
            return new JSONObject().put("number", value(lucky, "LuckyNumber"))
                    .put("date", date(value(lucky, "LuckyNumberDay")));
        });
        return data;
    }

    interface ReadResource { Object read() throws Exception; }

    JSONArray updates(String kind) throws Exception {
        return switch (kind) {
            case "grades" -> array("Grades", "Grades");
            case "attendance" -> attendance(Map.of(), false);
            case "events" -> array("HomeWorkAssignments", "HomeWorkAssignments");
            case "notices" -> array("SchoolNotices", "SchoolNotices");
            case "mail" -> mail();
            default -> throw new SectionUnavailable();
        };
    }

    static String updateKey(String kind, JSONObject item) {
        return switch (kind) {
            case "grades" -> value(item, "Id") + ":" + value(item, "Grade");
            case "attendance" -> value(item, "id") + ":" + value(item, "label");
            case "events" -> value(item, "Id") + ":" + value(item, "DueDate");
            case "notices" -> value(item, "Id");
            case "mail" -> flag(item, "unread") ? value(item, "id") : "";
            default -> "";
        };
    }

    private void section(JSONObject data, JSONObject prior, JSONObject health, String key, ReadResource read) throws JSONException {
        try {
            Object value = read.read();
            data.put(key, value);
            health.put(key, "ok");
        } catch (SectionUnavailable error) {
            health.put(key, "unavailable");
        } catch (Exception error) {
            boolean hasPrevious = prior.has(key);
            if (hasPrevious) data.put(key, prior.get(key));
            health.put(key, hasPrevious ? "stale" : "error");
        }
    }

    synchronized JSONObject week(LocalDate start) throws Exception {
        JSONObject verified = identity();
        JSONObject days = new JSONObject();
        readWeek(start, index(lookup("Subjects", "Subjects")), index(lookup("Users", "Users")),
                index(lookup("Classrooms", "Classrooms")), days);
        return new JSONObject().put("days", days).put("studentId", verified.getString("id"));
    }

    private void readWeek(LocalDate start, Map<String, JSONObject> subjects, Map<String, JSONObject> users,
                          Map<String, JSONObject> rooms, JSONObject output) throws Exception {
        JSONObject body = object(get(API + "Timetables?weekStart=" + start, false));
        JSONObject timetable = body.optJSONObject("Timetable");
        if (timetable == null) throw new IOException("Missing timetable");
        output.put(start.toString(), new JSONArray());
        for (int day = 1; day < 7; day++) output.put(start.plusDays(day).toString(), new JSONArray());
        var keys = timetable.keys();
        while (keys.hasNext()) {
            String date = keys.next();
            if (!date.matches("\\d{4}-\\d{2}-\\d{2}")) continue;
            var rows = timetable.optJSONArray(date);
            if (rows == null) continue;
            var lessons = new JSONArray();
            for (int i = 0; i < rows.length(); i++) {
                var slot = rows.optJSONArray(i);
                if (slot == null) addLesson(lessons, rows.optJSONObject(i), subjects, users, rooms);
                else for (int j = 0; j < slot.length(); j++) addLesson(lessons, slot.optJSONObject(j), subjects, users, rooms);
            }
            output.put(date, lessons);
        }
    }

    private void addLesson(JSONArray rows, JSONObject lesson, Map<String, JSONObject> subjects,
                           Map<String, JSONObject> users, Map<String, JSONObject> rooms) throws JSONException {
        if (lesson == null) return;
        String subject = subject(lesson, subjects);
        if (subject.isEmpty()) subject = "Zajęcia";
        rows.put(new JSONObject().put("period", value(lesson, "LessonNo"))
                .put("name", subject).put("from", time(value(lesson, "HourFrom")))
                .put("to", time(value(lesson, "HourTo")))
                .put("room", label(lesson, "Classroom", rooms, "Name", "Symbol"))
                .put("teacher", person(users.get(ref(lesson, "Teacher")), "FirstName", "LastName"))
                .put("status", flag(lesson, "IsCanceled") ? "canceled" : flag(lesson, "IsSubstitutionClass") ? "changed" : "regular")
                .put("note", plain(value(lesson, "SubstitutionNote"))));
    }

    private JSONArray grades(Map<String, JSONObject> subjects, Map<String, JSONObject> users) throws Exception {
        JSONArray rows = array("Grades", "Grades");
        var categories = index(lookup("Grades/Categories", "Categories"));
        boolean hasComments = false;
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row != null && row.optJSONArray("Comments") != null && row.optJSONArray("Comments").length() > 0) {
                hasComments = true;
                break;
            }
        }
        var comments = hasComments ? index(lookup("Grades/Comments", "Comments"))
                : java.util.Collections.<String, JSONObject>emptyMap();
        var grades = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row == null) continue;
            var category = categories.get(ref(row, "Category"));
            String band = flag(row, "IsFinal") ? "Roczna" : flag(row, "IsSemester") ? "Semestralna"
                    : flag(row, "IsFinalProposition") || flag(row, "IsSemesterProposition") ? "Propozycja" : "";
            String raw = value(row, "Grade");
            if (raw.isBlank()) continue;
            var item = new JSONObject().put("id", value(row, "Id")).put("value", raw)
                    .put("subject", subject(row, subjects)).put("category", value(category, "Name"))
                    .put("categoryId", ref(row, "Category"))
                    .put("date", date(value(row, "AddDate"))).put("weight", value(category, "Weight"))
                    .put("counts", flag(category, "CountToTheAverage") && band.isEmpty())
                    .put("semester", value(row, "Semester")).put("type", band)
                    .put("teacher", person(users.get(ref(row, "AddedBy")), "FirstName", "LastName"));
            var refs = row.optJSONArray("Comments");
            var text = new StringBuilder();
            if (refs != null) for (int c = 0; c < refs.length(); c++) {
                Object ref = refs.opt(c);
                var comment = comments.get(ref instanceof JSONObject object ? value(object, "Id") : String.valueOf(ref));
                String remark = plain(value(comment, "Text"));
                if (!remark.isEmpty()) {
                    if (text.length() > 0) text.append('\n');
                    text.append(remark);
                }
            }
            grades.put(item.put("comment", text.toString()));
        }
        return grades;
    }

    private JSONObject gradingSystem() throws Exception {
        if (gradingSystem == null) {
            var scale = object(get(API + "GradingSystem", false));
            double plus = Math.abs(scale.optDouble("plusValue"));
            double minus = Math.abs(scale.optDouble("minusValue"));
            if (!Double.isFinite(plus) || !Double.isFinite(minus) || plus > 1 || minus > 1) throw new SectionUnavailable();
            gradingSystem = new JSONObject().put("plus", plus).put("minus", minus).put("zero", flag(scale, "countZero"));
        }
        return gradingSystem;
    }

    private JSONArray events(Map<String, JSONObject> subjects) throws Exception {
        var categories = index(lookup("HomeWorks/Categories", "Categories"));
        var raw = array("HomeWorks", "HomeWorks");
        var events = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            var row = raw.optJSONObject(i);
            if (row == null) continue;
            String category = value(categories.get(ref(row, "Category")), "Name");
            String content = plain(value(row, "Content"));
            String title = firstLine(content);
            events.put(new JSONObject().put("id", "e-" + value(row, "Id")).put("title", title.isBlank() ? category : title)
                    .put("description", content).put("subject", subject(row, subjects)).put("kind", category)
                    .put("date", date(value(row, "Date"))).put("time", time(value(row, "TimeFrom"))));
        }
        return events;
    }

    private JSONArray homework(Map<String, JSONObject> subjects, Map<String, JSONObject> users) throws Exception {
        var rows = array("HomeWorkAssignments", "HomeWorkAssignments");
        var lessons = index(lookup("Lessons", "Lessons"));
        var homework = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row == null) continue;
            homework.put(new JSONObject().put("id", "h-" + value(row, "Id")).put("title", value(row, "Topic"))
                    .put("description", plain(value(row, "Text"))).put("kind", "Zadanie domowe")
                    .put("subject", subject(lessons.get(ref(row, "Lesson")), subjects))
                    .put("teacher", person(users.get(ref(row, "Teacher")), "FirstName", "LastName"))
                    .put("date", date(value(row, "DueDate"))).put("time", ""));
        }
        return homework;
    }

    private JSONArray attendance(Map<String, JSONObject> subjects) throws Exception {
        return attendance(subjects, true);
    }

    private JSONArray attendance(Map<String, JSONObject> subjects, boolean includePresence) throws Exception {
        var rows = array("Attendances", "Attendances");
        var lessons = index(lookup("Lessons", "Lessons"));
        var types = index(lookup("Attendances/Types", "Types"));
        var entries = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row == null) continue;
            var type = types.get(ref(row, "Type"));
            String label = value(type, "Name");
            String presence = value(type, "IsPresenceKind");
            boolean categorized = presence.matches("(?i)true|false|0|1");
            boolean present = flag(type, "IsPresenceKind");
            boolean ordinary = label.equalsIgnoreCase("Obecność");
            if (!includePresence && (ordinary || !categorized)) continue;
            entries.put(new JSONObject().put("id", value(row, "Id")).put("date", date(value(row, "Date")))
                    .put("period", value(row, "LessonNo")).put("subject", subject(lessons.get(ref(row, "Lesson")), subjects))
                    .put("label", label.isBlank() ? "Wpis frekwencji" : label)
                    .put("semester", value(row, "Semester")).put("ordinary", ordinary)
                    .put("absent", categorized && !present).put("present", categorized ? present : JSONObject.NULL));
        }
        return entries;
    }

    private JSONArray notices() throws Exception {
        var rows = array("SchoolNotices", "SchoolNotices");
        var notices = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row == null) continue;
            notices.put(new JSONObject().put("id", value(row, "Id")).put("title", value(row, "Subject"))
                    .put("description", plain(value(row, "Content"))).put("date", date(value(row, "CreationDate")))
                    .put("unread", !flag(row, "WasRead")));
        }
        return notices;
    }

    private JSONArray notes(Map<String, JSONObject> users) throws Exception {
        var rows = array("Notes", "Notes");
        var categories = index(lookup("Notes/Categories", "Categories"));
        var notes = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            var row = rows.optJSONObject(i);
            if (row == null) continue;
            String label = value(categories.get(ref(row, "Category")), "CategoryName");
            String type = value(row, "Positive");
            notes.put(new JSONObject().put("id", value(row, "Id"))
                    .put("title", label.isEmpty() ? "Uwaga" : label)
                    .put("description", plain(value(row, "Text"))).put("date", date(value(row, "Date")))
                    .put("teacher", person(users.get(ref(row, "Teacher")), "FirstName", "LastName"))
                    .put("sentiment", type.equals("0") ? "negative" : type.equals("1") ? "positive" : "neutral"));
        }
        return notes;
    }

    private void bootstrap() throws Exception {
        var result = get(WEB_MESSAGES, true);
        if (result.text().contains("Brak dostępu")) throw new SectionUnavailable();
        if (result.status() != 200) throw new IOException("Messages session unavailable");
        messagesSessionAt = System.currentTimeMillis();
    }

    private Object mailJson(String route) throws Exception {
        if (System.currentTimeMillis() - messagesSessionAt > TimeUnit.MINUTES.toMillis(8)) bootstrap();
        Result result = get(MAIL + route, false);
        if (result.status() == 401 || result.status() == 403) {
            bootstrap();
            result = get(MAIL + route, false);
        }
        return json(result);
    }

    private JSONArray mail() throws Exception {
        Object result = mailJson("inbox/messages?limit=30");
        JSONArray data = result instanceof JSONArray rows ? rows : result instanceof JSONObject object ? object.optJSONArray("data") : null;
        if (data == null) throw new IOException("Missing mailbox");
        var messages = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            var row = data.optJSONObject(i);
            if (row == null) continue;
            String name = value(row, "senderName");
            if (name.isBlank()) name = person(row, "senderFirstName", "senderLastName");
            messages.put(new JSONObject().put("id", value(row, "messageId")).put("sender", name)
                    .put("title", plain(maybeBase64(value(row, "topic")))).put("preview", decodeMessage(value(row, "content")))
                    .put("date", date(value(row, "sendDate"))).put("unread", value(row, "readDate").isBlank())
                    .put("attachment", flag(row, "isAnyFileAttached")));
        }
        return messages;
    }

    synchronized JSONObject message(String id, String studentId) throws Exception {
        if (!id.matches("[A-Za-z0-9_-]{1,120}") || !identity().getString("id").equals(studentId)) throw new SignInRequired();
        Object result = mailJson("inbox/messages/" + id);
        JSONObject row = result instanceof JSONObject object ? object.optJSONObject("data") : null;
        if (row == null) throw new IOException("Missing message");
        var names = new JSONArray();
        var attachments = row.optJSONArray("attachments");
        if (attachments != null) for (int i = 0; i < attachments.length(); i++) {
            var item = attachments.optJSONObject(i);
            if (item != null) names.put(value(item, "filename"));
        }
        return new JSONObject().put("body", decodeMessage(value(row, "Message"))).put("attachments", names);
    }

    private String subject(JSONObject object, Map<String, JSONObject> subjects) {
        return label(object, "Subject", subjects, "Name", "Short");
    }

    private String label(JSONObject object, String key, Map<String, JSONObject> map, String primary, String secondary) {
        if (object == null) return "";
        JSONObject entry = map.get(ref(object, key));
        if (entry == null) entry = object.optJSONObject(key);
        String name = value(entry, primary);
        return name.isEmpty() ? value(entry, secondary) : name;
    }

    static String value(JSONObject object, String key) {
        if (object == null || object.isNull(key)) return "";
        Object data = object.opt(key);
        return data instanceof JSONObject || data instanceof JSONArray ? "" : String.valueOf(data).strip();
    }

    private static String ref(JSONObject object, String key) {
        if (object == null) return "";
        var nested = object.optJSONObject(key);
        return nested == null ? value(object, key) : value(nested, "Id");
    }

    private static String person(JSONObject object, String first, String last) {
        return (value(object, first) + " " + value(object, last)).strip();
    }

    private static boolean flag(JSONObject object, String key) {
        String value = value(object, key);
        return value.equals("1") || value.equalsIgnoreCase("true");
    }

    static String date(String value) {
        if (value.length() < 10) return "";
        String date = value.substring(0, 10);
        return date.matches("\\d{4}-\\d{2}-\\d{2}") ? date : "";
    }

    private static String time(String value) {
        return value.length() >= 5 && value.substring(0, 5).matches("\\d{2}:\\d{2}") ? value.substring(0, 5) : "";
    }

    private static String firstLine(String value) {
        String line = value.split("\\R", 2)[0];
        return line.length() > 85 ? line.substring(0, 82).strip() + "…" : line;
    }

    static String plain(String text) {
        if (text.isEmpty()) return "";
        return Html.fromHtml(text.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1>", ""), Html.FROM_HTML_MODE_COMPACT)
                .toString().replace('\u00a0', ' ').strip();
    }

    private static String maybeBase64(String original) {
        if (!original.matches("(?s)[A-Za-z0-9+/=\\r\\n]{4,}")) return original;
        try {
            var bytes = Base64.decode(original, Base64.DEFAULT);
            String decoded = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return decoded.codePoints().anyMatch(c -> Character.isISOControl(c) && c != 10 && c != 13 && c != 9)
                    ? original : decoded;
        } catch (Exception error) {
            return original;
        }
    }

    static String decodeMessage(String original) {
        String value = maybeBase64(original);
        int start = value.indexOf("<![CDATA[");
        int end = start < 0 ? -1 : value.indexOf("]]>", start);
        if (start >= 0) value = end < 0 ? value.substring(start + 9) : value.substring(start + 9, end);
        return plain(value);
    }
}
