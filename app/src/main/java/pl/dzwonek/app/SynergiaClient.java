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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;

final class SynergiaClient {
    static final String SYNERGIA = "synergia.librus.pl";
    static final String MESSAGES = "wiadomosci.librus.pl";
    static final String SANDBOX = "sandbox.librus.pl";
    static final String PORTAL = "https://portal.librus.pl/rodzina";
    static final String WEB_MESSAGES = "https://" + SYNERGIA + "/wiadomosci3";
    static final ZoneId POLAND = ZoneId.of("Europe/Warsaw");
    private static final String API = "https://" + SYNERGIA + "/gateway/api/2.0/";
    private static final String MAIL = "https://" + MESSAGES + "/api/";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().followRedirects(false)
            .followSslRedirects(false).connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS).callTimeout(16, TimeUnit.SECONDS).build();
    private static final OkHttpClient FILE_HTTP = HTTP.newBuilder().callTimeout(3, TimeUnit.MINUTES).build();
    private static final OkHttpClient SEND_HTTP = HTTP.newBuilder().retryOnConnectionFailure(false).build();
    private static final OkHttpClient LINK_HTTP = new OkHttpClient.Builder().followRedirects(false)
            .followSslRedirects(false).connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS).build();
    private static final Pattern LIBLINK_URL = Pattern.compile("https?://(?:www\\.)?liblink\\.pl/[A-Za-z0-9_/?=&.%-]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANCHOR_TAG = Pattern.compile("(?is)<a\\b[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>");
    private static final Map<String, String> LIBLINK_CACHE = new ConcurrentHashMap<>();

    record Result(int status, String text) {}
    private record Lookup(long readAt, JSONArray rows) {}
    static final class SignInRequired extends IOException {}
    static final class SectionUnavailable extends IOException {}
    static final class SendRejected extends IOException {}
    static final class SendUncertain extends IOException {}
    static final class LoginRejected extends IOException {
        LoginRejected(String message) { super(message); }
    }
    static final class WebLoginRequired extends IOException {}
    static final java.util.Set<String> FOLDERS = java.util.Set.of("inbox", "outbox", "archive/inbox", "archive/outbox",
            "notes", "alerts", "substitutions", "absences", "justifications", "trash");
    private final Map<String, Lookup> lookups = new HashMap<>();
    private final CookieManager cookies;
    private String principal = "";
    private long messagesSessionAt;
    private JSONObject gradingSystem;

    SynergiaClient(CookieManager cookies) { this.cookies = cookies; }

    static boolean trustedHost(String host) {
        return host != null && (host.equals(SYNERGIA) || host.equals(MESSAGES)
                || host.equals("api.librus.pl") || host.equals("portal.librus.pl")
                || host.equals("konto.librus.pl") || host.equals("rodzina.librus.pl") || host.equals(SANDBOX));
    }

    static void saveAttachment(CookieManager cookies, String address, android.content.ContentResolver resolver, android.net.Uri target) throws IOException {
        HttpUrl url = HttpUrl.parse(address);
        if (!"content".equals(target.getScheme())) throw new IOException("Invalid target");
        for (int hop = 0; hop < 8; hop++) {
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
                writeFile(body, resolver, target);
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
        for (int hop = 0; hop < 8; hop++) {
            var request = authenticatedRequest(cookies, url)
                    .header("Accept", "application/json, text/html;q=0.8");
            try (var response = HTTP.newCall(request.build()).execute()) {
                for (String value : response.headers("Set-Cookie")) cookies.setCookie(url.toString(), value);
                String next = response.header("Location");
                if (follow && response.isRedirect() && next != null) {
                    url = url.resolve(next);
                    if (url != null && "http".equals(url.scheme()) && trustedHost(url.host()) && url.port() == 80) {
                        url = url.newBuilder().scheme("https").port(443).build();
                    }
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

    synchronized JSONObject signIn(String login, String password) throws Exception {
        if (login == null || login.isBlank() || password == null || password.isEmpty()) {
            throw new LoginRejected("Podaj login i hasło.");
        }
        String authStart = "https://" + SYNERGIA + "/loguj/portalRodzina";
        String authPost = "https://api.librus.pl/OAuth/Authorization?client_id=46";
        Result init = get(authStart, true);
        if (init.status() != 200) throw new IOException("Authorization init failed");
        var form = new FormBody.Builder()
                .add("action", "login")
                .add("login", login.trim())
                .add("pass", password)
                .build();
        HttpUrl postUrl = HttpUrl.parse(authPost);
        var request = new Request.Builder()
                .url(postUrl)
                .post(form)
                .header("x-baner", banerHeader())
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", "https://api.librus.pl")
                .header("Referer", authPost)
                .header("Accept", "application/json, text/javascript, */*; q=0.01");
        String cookie = cookies.getCookie(authPost);
        if (cookie != null && !cookie.isBlank()) request.header("Cookie", cookie);
        JSONObject body;
        try (var response = HTTP.newCall(request.build()).execute()) {
            for (String value : response.headers("Set-Cookie")) cookies.setCookie(authPost, value);
            if (response.body() == null) throw new IOException("Empty login response: " + response.code());
            String text = response.body().string();
            if (!(new JSONTokener(text).nextValue() instanceof JSONObject obj)) {
                throw new IOException("Invalid login response: " + response.code());
            }
            body = obj;
        }
        String status = value(body, "status");
        if ("ok".equals(status)) {
            String goTo = value(body, "goTo");
            HttpUrl target = goTo.isEmpty() ? null : postUrl.resolve(goTo);
            if (target == null || !target.isHttps() || target.port() != 443 || !trustedHost(target.host())) {
                throw new IOException("Invalid redirect target");
            }
            get(target.toString(), true);
            cookies.flush();
            return identity();
        }
        if ("actionRequired".equals(status)) throw new WebLoginRequired();
        String message = loginError(body);
        if (message.toLowerCase().contains("captcha")) throw new WebLoginRequired();
        throw new LoginRejected(message);
    }

    private static String loginError(JSONObject body) {
        JSONArray errors = body.optJSONArray("errors");
        if (errors != null) {
            for (int i = 0; i < errors.length(); i++) {
                Object entry = errors.opt(i);
                if (entry instanceof JSONObject obj) {
                    String msg = value(obj, "message");
                    if (!msg.isEmpty()) return msg;
                } else if (entry instanceof String str && !str.isBlank()) {
                    return str.strip();
                }
            }
        }
        return "Nieprawidłowy login lub hasło.";
    }

    private static String banerHeader() {
        return shiftChars(Double.toString(Math.random())) + "_" + shiftChars(Long.toString(System.currentTimeMillis()));
    }

    private static String shiftChars(String value) {
        var out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) out.append((char) (value.charAt(i) + 20));
        return out.toString();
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
            var files = new JSONArray();
            var attachments = row.optJSONArray("HomeworkAssigmentFiles");
            if (attachments != null) for (int j = 0; j < attachments.length(); j++) {
                var attachment = attachments.optJSONObject(j);
                String id = value(attachment, "Id");
                if (id.matches("[0-9]{1,18}")) files.put(new JSONObject().put("id", id).put("name", value(attachment,"Name")));
            }
            homework.put(new JSONObject().put("id", "h-" + value(row, "Id")).put("title", value(row, "Topic"))
                    .put("description", plain(value(row, "Text"))).put("kind", "Zadanie domowe")
                    .put("subject", subject(lessons.get(ref(row, "Lesson")), subjects))
                    .put("teacher", person(users.get(ref(row, "Teacher")), "FirstName", "LastName"))
                    .put("date", date(value(row, "DueDate"))).put("time", "").put("attachments", files)
                    .put("submissionRequired", flag(row,"MustSendAttachFile")));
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
        return mailbox("inbox", 1).getJSONArray("items");
    }

    synchronized JSONObject mailbox(String folder, int page) throws Exception {
        if (!FOLDERS.contains(folder) || page < 1 || page > 500) throw new SectionUnavailable();
        Object result = mailJson(folder + "/messages?limit=30&page=" + page);
        JSONArray data = result instanceof JSONArray rows ? rows : result instanceof JSONObject object ? object.optJSONArray("data") : null;
        if (data == null) throw new IOException("Missing mailbox");
        var messages = new JSONArray();
        boolean outgoing = folder.endsWith("outbox");
        for (int i = 0; i < data.length(); i++) {
            var row = data.optJSONObject(i);
            if (row == null) continue;
            String prefix = outgoing ? "receiver" : "sender";
            String name = value(row, prefix + "Name");
            if (name.isBlank()) name = person(row, prefix + "FirstName", prefix + "LastName");
            messages.put(new JSONObject().put("id", value(row, "messageId")).put("sender", name)
                    .put("folder", folder)
                    .put("title", plain(maybeBase64(value(row, "topic")))).put("preview", decodeMessage(value(row, "content")))
                    .put("date", date(value(row, "sendDate"))).put("unread", !outgoing && value(row, "readDate").isBlank())
                    .put("attachment", flag(row, "isAnyFileAttached")));
        }
        int total = result instanceof JSONObject envelope ? envelope.optInt("total", -1) : -1;
        return new JSONObject().put("items", messages).put("more", total >= 0 ? page * 30 < total : data.length() == 30);
    }

    private JSONObject fullMessage(String folder, String id) throws Exception {
        if (!FOLDERS.contains(folder) || id == null || !id.matches("[A-Za-z0-9_-]{1,120}")) throw new SectionUnavailable();
        Object result = mailJson(folder + "/messages/" + id);
        JSONObject row = result instanceof JSONObject object ? object.optJSONObject("data") : null;
        if (row == null) throw new IOException("Missing message");
        return row;
    }

    synchronized JSONObject message(String folder, String id, String studentId) throws Exception {
        verifyStudent(studentId);
        var row = fullMessage(folder, id);
        var names = new JSONArray();
        var attachments = row.optJSONArray("attachments");
        if (attachments != null) for (int i = 0; i < attachments.length(); i++) {
            var item = attachments.optJSONObject(i);
            if (item != null) names.put(new JSONObject().put("name", value(item, "filename")).put("id", value(item, "id")));
        }
        var receipts = new JSONArray();
        var recipients = row.optJSONArray("receivers");
        if (recipients != null) for (int i = 0; i < recipients.length(); i++) {
            var recipient = recipients.optJSONObject(i);
            if (recipient != null) receipts.put(new JSONObject().put("name", person(recipient, "firstName", "lastName"))
                    .put("date", value(recipient, "readed")));
        }
        return new JSONObject().put("body", decodeMessage(value(row, "Message"))).put("attachments", names)
                .put("receipts", receipts).put("reply", "inbox".equals(folder) && canReply(row));
    }

    private static boolean canReply(JSONObject message) {
        return !flag(message, "noReply") && !flag(message, "isMessageWithdrawn") && !value(message, "senderId").isBlank();
    }

    void verifyStudent(String studentId) throws Exception {
        if (!identity().getString("id").equals(studentId)) throw new SignInRequired();
    }

    record Recipient(String id, String name, String availability) {
        @Override public String toString() { return name + (availability.isEmpty() ? "" : " · " + availability); }
    }
    record Recipients(String id, String name) {
        @Override public String toString() { return name; }
    }

    synchronized java.util.List<Recipients> recipientGroups() throws Exception {
        Object response = mailJson("receivers/types?includeClass=true");
        var outer = response instanceof JSONObject object ? object.optJSONObject("data") : null;
        var rows = outer == null ? null : outer.optJSONArray("list");
        if (rows == null) throw new SectionUnavailable();
        var groups = new java.util.ArrayList<Recipients>();
        for (int i = 0; i < rows.length(); i++) {
            var group = rows.optJSONObject(i);
            String id = value(group, "id");
            if (id.matches("[a-zA-Z0-9_-]{1,60}")) groups.add(new Recipients(id, value(group,"name")));
        }
        return groups;
    }

    synchronized java.util.List<Recipient> recipients(String group) throws Exception {
        if (group == null || !group.matches("[a-zA-Z0-9_-]{1,60}")) throw new SectionUnavailable();
        Object response = mailJson("receivers/groups/school-employees?receiverType=" + group);
        var rows = response instanceof JSONObject object ? object.optJSONArray("receivers") : null;
        if (rows == null) throw new SectionUnavailable();
        var result = new java.util.ArrayList<Recipient>();
        for (int i = 0; i < rows.length(); i++) {
            var entry = rows.optJSONObject(i);
            String id = value(entry, "accountId"), label = value(entry, "label");
            var status = entry == null ? null : entry.optJSONObject("availabilityStatus");
            String availability = status != null && status.has("isAvailable") && !flag(status,"isAvailable")
                    ? "niedostępny" : "";
            if (!id.isBlank() && !label.isBlank()) result.add(new Recipient(id, label, availability));
        }
        return result;
    }

    synchronized Recipient replyRecipient(String id, String fallback) throws Exception {
        var row = fullMessage("inbox", id);
        if (!canReply(row)) throw new SectionUnavailable();
        String name = value(row, "senderName");
        return new Recipient(value(row, "senderId"), name.isBlank() ? fallback : name, "");
    }

    synchronized String attachmentLink(String folder, String id, String file) throws Exception {
        if (folder == null || folder.startsWith("archive/") || file == null || !file.matches("[A-Za-z0-9_-]{1,120}")) {
            throw new SectionUnavailable();
        }
        var attachments = fullMessage(folder, id).optJSONArray("attachments");
        boolean found = false;
        if (attachments != null) for (int i = 0; i < attachments.length(); i++) {
            if (file.equals(value(attachments.optJSONObject(i), "id"))) { found = true; break; }
        }
        if (!found) throw new SectionUnavailable();
        var response = mailJson("attachments/" + file + "/messages/" + id);
        var row = response instanceof JSONObject object ? object.optJSONObject("data") : null;
        return sandboxLink(value(row,"downloadLink")).toString();
    }

    private static HttpUrl sandboxLink(String address) throws IOException {
        var url = HttpUrl.parse(address);
        if (url == null || !url.isHttps() || url.port() != 443 || !SANDBOX.equals(url.host())
                || !url.encodedPath().matches("/GetFile/[A-Za-z0-9._~%+=-]{1,900}/?")
                || !url.username().isEmpty() || !url.password().isEmpty()) throw new IOException("Invalid download link");
        return url;
    }

    static void downloadSandbox(CookieManager cookies, String address, android.content.ContentResolver resolver, android.net.Uri target)
            throws IOException {
        var url = sandboxLink(address);
        try (var response = FILE_HTTP.newCall(authenticatedRequest(cookies, url).build()).execute()) {
            if (!response.isSuccessful()) throw new IOException("Attachment unavailable");
            for (String cookie : response.headers("Set-Cookie")) cookies.setCookie(url.toString(), cookie);
        }
        var path = url.encodedPath();
        var file = url.newBuilder().encodedPath(path.endsWith("/") ? path + "get" : path + "/get").build();
        for (int attempt = 0; attempt < 15; attempt++) {
            var request = authenticatedRequest(cookies, file).header("Referer", url.toString()).build();
            try (var response = FILE_HTTP.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) throw new IOException("Attachment unavailable");
                if (response.header("Content-Disposition") != null) {
                    writeFile(response.body(), resolver, target);
                    return;
                }
                var mime = response.body().contentType();
                if (mime == null || !"html".equalsIgnoreCase(mime.subtype())) throw new IOException("Missing attachment");
            }
            if (attempt == 14) break;
            try { Thread.sleep(5_000); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); throw new IOException(stopped); }
        }
        throw new IOException("Librus did not prepare the file");
    }

    private static void writeFile(okhttp3.ResponseBody body, android.content.ContentResolver resolver, android.net.Uri target)
            throws IOException {
        if (!"content".equals(target.getScheme())) throw new IOException("Invalid target");
        try (var input = body.byteStream(); var output = resolver.openOutputStream(target, "wt")) {
            if (output == null) throw new IOException("Destination unavailable");
            byte[] buffer = new byte[64 * 1024];
            int size;
            while ((size = input.read(buffer)) != -1) output.write(buffer, 0, size);
        }
    }

    void schoolFile(String id, android.content.ContentResolver resolver, android.net.Uri target) throws IOException {
        var address = HttpUrl.parse("https://" + SYNERGIA + "/pliki_szkoly/pobierz/" + id);
        try (var response = FILE_HTTP.newCall(authenticatedRequest(cookies, address).build()).execute()) {
            String next = response.header("Location");
            if (response.isRedirect() && next != null) {
                var redirect = address.resolve(next);
                if (redirect == null || !SANDBOX.equals(redirect.host())) throw new IOException("Invalid file redirect");
                downloadSandbox(cookies, redirect.toString(), resolver, target);
            } else {
                if (!response.isSuccessful() || response.body() == null || response.header("Content-Disposition") == null
                        || !"content".equals(target.getScheme())) throw new IOException("School file unavailable");
                writeFile(response.body(), resolver, target);
            }
        }
    }

    private static String firstValue(JSONObject row, String... keys) {
        for (String key : keys) {
            String result = value(row,key);
            if (!result.isBlank()) return result;
        }
        return "";
    }

    synchronized JSONArray schoolModule(String kind) throws Exception {
        JSONArray raw = switch (kind) {
            case "excuses" -> array("Justifications", "data");
            case "topics" -> array("Realizations", "Realizations");
            case "planned" -> {
                var planned = object(get(API + "PlannedLessons", false));
                var items = planned.optJSONArray("Realizations");
                if (items == null) items = planned.optJSONArray("PlannedLessons");
                if (items == null) throw new SectionUnavailable();
                yield items;
            }
            case "files" -> array("SchoolFiles", "Data");
            case "trips" -> array("SchoolTrips", "Data");
            case "days" -> array("SchoolFreeDays", "SchoolFreeDays");
            case "conferences" -> array("ParentTeacherConferences", "ParentTeacherConferences");
            case "library" -> array("EbiblioLendings", "lendings");
            case "points" -> array("PointGrades", "Grades");
            case "descriptive" -> array("DescriptiveGrades", "Grades");
            case "behaviour" -> array("BehaviourGrades/Points", "Grades");
            default -> throw new SectionUnavailable();
        };
        var results = new JSONArray();
        if (raw.length() == 0) return results;
        var subjects = java.util.Set.of("points","descriptive","topics","planned").contains(kind)
                ? index(lookup("Subjects","Subjects")) : Map.<String, JSONObject>of();
        var lessons = kind.equals("topics") || kind.equals("planned") ? index(lookup("Lessons","Lessons")) : Map.<String, JSONObject>of();
        var categories = switch (kind) {
            case "points" -> index(lookup("PointGrades/Categories","Categories"));
            case "descriptive" -> index(lookup("DescriptiveGrades/Skills","Skills"));
            case "behaviour" -> index(lookup("BehaviourGrades/Types","Types"));
            default -> Map.<String, JSONObject>of();
        };
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.optJSONObject(i);
            if (row == null) continue;
            String id = firstValue(row, "id","Id","identifier");
            String title = "", subject = "", description = "", badge = "", end = "";
            String start = date(firstValue(row, "Date","AddDate","addedOnDate","lendedAt","termFrom","DateFrom","dateFrom","postDate"));
            switch (kind) {
                case "topics", "planned" -> {
                    title = plain(firstValue(row,"Topic","Title","Name"));
                    subject = subject(lessons.get(ref(row,"Lesson")), subjects);
                    description = plain(firstValue(row,"Content","Description","Text"));
                    badge = value(row,"LessonNo");
                }
                case "excuses" -> {
                    title = switch (value(row,"justificationStatus")) {
                        case "accept", "accepted" -> "Zaakceptowane";
                        case "reject", "rejected" -> "Odrzucone";
                        case "pending", "awaiting", "waiting" -> "Oczekuje";
                        default -> "Usprawiedliwienie";
                    };
                    description = plain(value(row,"messageFromParent"));
                    end = date(value(row,"dateTo"));
                    var entries = row.optJSONArray("lessons");
                    if (entries != null && entries.length() > 0) {
                        var dates = new java.util.ArrayList<String>();
                        for (int n = 0; n < entries.length(); n++) {
                            var lesson = entries.optJSONObject(n);
                            dates.add(value(lesson,"date") + " · lekcja " + value(lesson,"number"));
                        }
                        description = (description + "\n\n" + String.join("\n", dates)).strip();
                    }
                }
                case "files" -> title = value(row,"displayName");
                case "trips" -> {
                    title = value(row,"destination");
                    subject = value(row,"locomotion");
                    description = plain(value(row,"route"));
                    end = date(value(row,"termTo"));
                }
                case "days" -> { title = value(row,"Name"); end = date(value(row,"DateTo")); }
                case "conferences" -> { title = plain(value(row,"Topic")); badge = time(value(row,"Time")); }
                case "library" -> { title = value(row,"title"); subject = value(row,"author"); }
                case "points", "descriptive", "behaviour" -> {
                    var category = categories.get(ref(row, kind.equals("points") ? "Category" : kind.equals("descriptive") ? "Skill" : "BehaviourGrade"));
                    title = kind.equals("behaviour") ? "Zachowanie" : subject(row, subjects);
                    subject = value(category,"Name");
                    badge = switch (kind) {
                        case "points" -> firstValue(row,"GradeValue","Grade") + (value(category,"ValueTo").isEmpty() ? "" : "/" + value(category,"ValueTo"));
                        case "descriptive" -> firstValue(row,"Map","RealGradeValue");
                        default -> firstValue(row,"ShortName","Value","Text");
                    };
                    if (kind.equals("behaviour") && badge.isBlank()) badge = value(category,"Shortcut");
                }
            }
            if (title.isBlank() && badge.isBlank() && description.isBlank()) continue;
            results.put(new JSONObject().put("id",id).put("title",title).put("subject",subject).put("description",description)
                    .put("date",start).put("end",end).put("badge",badge));
        }
        return results;
    }

    synchronized void send(String student, String replyId, java.util.List<Recipient> recipients, String subject, String message)
            throws Exception {
        verifyStudent(student);
        mailJson("me");
        var receivers = new JSONArray();
        String path = "messages";
        if (replyId != null) {
            if (!replyId.matches("[0-9]{1,15}") || recipients.size() != 1) throw new SendRejected();
            var sender = replyRecipient(replyId, "");
            if (!sender.id().equals(recipients.get(0).id())) throw new SendRejected();
            path += "/reply";
        }
        if (recipients.isEmpty() || recipients.size() > 30 || subject.isBlank() || subject.length() > 220
                || message.isBlank() || message.length() > 12000) throw new SendRejected();
        for (var receiver : recipients) receivers.put(new JSONObject().put("accountId", receiver.id()));
        var payload = new JSONObject().put("receivers", new JSONObject().put("schoolReceivers", receivers))
                .put("topic", encode(subject)).put("content", encode(escapeMail(message)))
                .put("storageId", JSONObject.NULL).put("category", "normal");
        if (replyId != null) payload.put("originalMessageId", Long.parseLong(replyId));
        var bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        var body = new RequestBody() {
            @Override public MediaType contentType() { return MediaType.get("application/json; charset=utf-8"); }
            @Override public long contentLength() { return bytes.length; }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(okio.BufferedSink sink) throws IOException { sink.write(bytes); }
        };
        var request = authenticatedRequest(cookies, HttpUrl.parse(MAIL + path))
                .header("Origin", "https://" + MESSAGES).header("Accept", "application/json")
                .post(body).build();
        // A follow-up POST can duplicate a message when the server already accepted it.
        try (var response = SEND_HTTP.newCall(request).execute()) {
            if (response.code() >= 400 && response.code() < 500) throw new SendRejected();
            if (!response.isSuccessful()) throw new SendUncertain();
            String answer = response.body() == null ? "" : response.peekBody(32768).string().strip();
            if (!answer.isEmpty() && (!(new JSONTokener(answer).nextValue() instanceof JSONObject json)
                    || json.has("errors") && !json.isNull("errors"))) throw new SendUncertain();
        } catch (SendRejected error) {
            throw error;
        } catch (Exception error) {
            throw new SendUncertain();
        }
    }

    private static String encode(String value) {
        return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    static String escapeMail(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;").replace("\r\n", "\n").replace("\r", "\n").replace("\n", "<br>");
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
        String cleaned = text.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1>", "")
                .replace("\r\n", "\n").replace('\r', '\n');
        if (!cleaned.matches("(?is).*<(?:br|p|div|li|tr|h[1-6]|blockquote)\\b.*")) {
            cleaned = cleaned.replace("\n", "<br>");
        } else {
            cleaned = cleaned.replaceAll("(?is)<li\\b[^>]*>", "<br>• ")
                    .replaceAll("(?is)</td>\\s*<td\\b[^>]*>", " · ")
                    .replaceAll("(?is)</tr>", "<br>");
        }
        return Html.fromHtml(cleaned, Html.FROM_HTML_MODE_COMPACT)
                .toString()
                .replace('\u00a0', ' ')
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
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
        value = expandAnchors(value);
        return replaceLiblinks(plain(value));
    }

    private static String expandAnchors(String html) {
        Matcher matcher = ANCHOR_TAG.matcher(html);
        var out = new StringBuffer();
        while (matcher.find()) {
            String href = resolveLiblink(matcher.group(1));
            String label = plain(matcher.group(2));
            String replacement = label.isEmpty() || label.equalsIgnoreCase(href) || LIBLINK_URL.matcher(label).matches()
                    ? href
                    : label + " (" + href + ")";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String replaceLiblinks(String text) {
        Matcher matcher = LIBLINK_URL.matcher(text);
        var out = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(resolveLiblink(matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String resolveLiblink(String raw) {
        if (raw == null || !LIBLINK_URL.matcher(raw).matches()) return raw == null ? "" : raw;
        String cached = LIBLINK_CACHE.get(raw);
        if (cached != null) return cached;
        HttpUrl url = HttpUrl.parse(raw);
        if (url == null) return raw;
        String current = url.toString();
        for (int hop = 0; hop < 3; hop++) {
            HttpUrl parsed = HttpUrl.parse(current);
            if (parsed == null || !"liblink.pl".equalsIgnoreCase(parsed.host()) && !"www.liblink.pl".equalsIgnoreCase(parsed.host())) {
                LIBLINK_CACHE.put(raw, current);
                return current;
            }
            if (!"https".equals(parsed.scheme())) parsed = parsed.newBuilder().scheme("https").port(443).build();
            try (var response = LINK_HTTP.newCall(new Request.Builder().url(parsed).get().build()).execute()) {
                String location = response.header("Location");
                if (response.isRedirect() && location != null) {
                    HttpUrl next = parsed.resolve(location);
                    if (next == null) break;
                    current = next.toString();
                    continue;
                }
                if (response.isSuccessful() && response.body() != null) {
                    String body = response.body().string();
                    String extracted = extractTargetUrl(body);
                    if (extracted != null) {
                        LIBLINK_CACHE.put(raw, extracted);
                        return extracted;
                    }
                }
                break;
            } catch (Exception ignored) {
                break;
            }
        }
        return raw;
    }

    private static String extractTargetUrl(String html) {
        Matcher link = ANCHOR_TAG.matcher(html);
        while (link.find()) {
            String href = link.group(1);
            if (href.startsWith("http://") || href.startsWith("https://")) {
                HttpUrl parsed = HttpUrl.parse(href);
                if (parsed != null && !"liblink.pl".equalsIgnoreCase(parsed.host()) && !"www.liblink.pl".equalsIgnoreCase(parsed.host())) {
                    return parsed.toString();
                }
            }
        }
        return null;
    }
}
