package ru.mirea.orbita;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;

/** Pulse gRPC-Web messages for the signed-in student's grades and personal attendance. */
final class MireaAcademicApi {
    static final String ORIGIN = "https://pulse.mirea.ru";
    private static final String UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final String ATTENDANCE = "fc76ecc6-3ac7-5a50-9694-72e0bf301976";

    static final class SignInRequired extends IOException {}
    record Category(String name, double points, Double maximum) {}
    record Course(String id, String name, int term, Double total, Double maximum, Double attendance,
                  List<Category> categories, Double threshold, String thresholdName, int present, int lessons) {}
    record DailyMark(String subject, long start, int type, String disciplineId, String lessonId, String subgroup, String teacher) {}
    private static final Map<String, String> CATEGORY_NAMES = categoryNames();

    private static Map<String, String> categoryNames() {
        var names = new HashMap<String, String>();
        names.put(ATTENDANCE, "Посещения");
        names.put("e8e1272c-63b2-5a17-b60d-4b7aac78169e", "Текущий контроль");
        names.put("b05e81e2-8c9b-5050-97d5-0d0c7c232468", "Семестровый контроль");
        names.put("5bd0a6c7-53e5-5c7d-aa6b-0dd8356a366c", "Достижения");
        names.put("d88ec1f5-9400-5bae-9b58-b4c2f64a9f1f", "Дополнительные");
        return names;
    }
    record Field(int number, Object value) {}

    private static final long VISITING_LOGS_TTL_MS = 180_000L;
    private record CachedVisitingLogs(VisitingLogs logs, long expiresAt) {}
    private static final java.util.Map<String, CachedVisitingLogs> VISITING_LOGS_CACHE = new java.util.LinkedHashMap<>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, CachedVisitingLogs> eldest) {
            return size() > 4;
        }
    };
    private static final java.util.concurrent.ExecutorService JOURNAL_POOL = java.util.concurrent.Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "orbita-journal");
        thread.setDaemon(true);
        return thread;
    });

    private final String cookie;

    MireaAcademicApi(String cookie) {
        this.cookie = cookie;
    }

    private VisitingLogs cachedVisitingLogs() throws IOException {
        long now = System.currentTimeMillis();
        synchronized (VISITING_LOGS_CACHE) {
            var cached = VISITING_LOGS_CACHE.get(cookie);
            if (cached != null && cached.expiresAt() > now) return cached.logs();
        }
        byte[] response = request("rtu_tc.attendance.api.VisitingLogService/GetAvailableVisitingLogsOfStudent", new byte[0]);
        var data = fields(response);
        VisitingLogs logs = visitingLogs(data);
        if (logs.ids().isEmpty()) {
            for (var wrapped : safeMessages(data, 1)) {
                var candidate = visitingLogs(wrapped);
                if (!candidate.ids().isEmpty()) { logs = candidate; break; }
            }
        }
        if (!logs.student().isEmpty()) {
            synchronized (VISITING_LOGS_CACHE) {
                VISITING_LOGS_CACHE.put(cookie, new CachedVisitingLogs(logs, now + VISITING_LOGS_TTL_MS));
            }
        }
        return logs;
    }

    void verifySession() throws IOException {
        request("rtu_tc.attendance.api.VisitingLogService/GetAvailableVisitingLogsOfStudent", new byte[0]);
    }

    static int serviceStatus(String url) {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL(url).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("HEAD");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            return connection.getResponseCode();
        } catch (IOException error) {
            return 0;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    List<Course> grades() throws IOException {
        String student;
        try {
            student = cachedVisitingLogs().student();
        } catch (SignInRequired error) {
            throw error;
        } catch (IOException error) {
            student = "";
        }
        if (student.isEmpty()) {
            byte[] journals = request("rtu_tc.attendance.api.VisitingLogService/GetAvailableVisitingLogsOfStudent", new byte[0]);
            student = studentId(fields(journals));
            if (student.isEmpty()) {
                for (var wrapped : messages(fields(journals), 1)) {
                    student = studentId(wrapped);
                    if (!student.isEmpty()) break;
                }
            }
        }
        if (student.isEmpty()) throw new IOException("В МИРЭА не найдена запись студента");
        var plans = fields(request("rtu_tc.student.api.StudentService/GetStudentTermPlansWithDisciplines", strings(1, java.util.Collections.singletonList(student))));
        var ids = new LinkedHashSet<String>();
        var terms = new HashMap<String, Integer>();
        var termByWorkPlan = new HashMap<String, Integer>();
        var sports = new ArrayList<Course>();
        for (var plan : messages(plans, 1)) {
            Double term = number(plan, 1);
            if (term == null) continue;
            for (int group : new int[]{2, 3}) {
                for (var entry : messages(plan, group)) {
                    var discipline = message(entry, 1);
                    String id = string(discipline, 1);
                    if (!id.matches(UUID)) continue;
                    ids.add(id);
                    String name = string(discipline, 2);
                    if (isPhysicalEducation(name) && term.intValue() > 0
                        && (group == 3 || !messages(entry, 2).isEmpty())) {
                        sports.add(new Course(id, name, term.intValue(), null, null, null, java.util.Collections.emptyList(), null, "", 0, 0));
                    }
                    terms.merge(id, term.intValue(), Math::max);
                    if (group == 2) {
                        for (var element : messages(entry, 2)) {
                            termByWorkPlan.put(string(element, 1), term.intValue());
                        }
                    }
                }
            }
        }
        if (ids.isEmpty()) return java.util.Collections.emptyList();
        var query = new ByteArrayOutputStream();
        query.write(strings(1, ids));
        query.write(strings(2, java.util.Collections.singletonList(student)));
        var reports = fields(request("rtu_tc.attendance.api.LearnRatingScoreService/GetAttendancesAndLRSByDisciplinesIds", query.toByteArray()));
        var result = courses(reports, terms, termByWorkPlan);
        int currentTerm = result.stream().mapToInt(Course::term).max().orElse(0);
        for (Course sport : sports) {
            if (currentTerm > 0 && sport.term() > currentTerm) continue;
            if (result.stream().noneMatch(course -> course.id().equals(sport.id()) && course.term() == sport.term())) {
                result.add(sport);
            }
        }
        return result;
    }

    private static boolean isPhysicalEducation(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("физическая культура") || lower.contains("физической культуре") || lower.contains("физкультура");
    }

    static List<Course> courses(List<Field> reports, Map<String, Integer> terms, Map<String, Integer> termByWorkPlan) throws IOException {
        var courses = new ArrayList<Course>();
        var periodTerms = new HashMap<String, Integer>();
        for (var report : messages(reports, 1)) {
            for (var part : messages(report, 3)) {
                for (var rating : messages(part, 4)) {
                    Integer term = termByWorkPlan.get(string(rating, 1));
                    String period = periodKey(part);
                    if (term != null && !period.isEmpty()) periodTerms.put(period, term);
                }
            }
        }
        for (var report : messages(reports, 1)) {
            String name = string(report, 2);
            if (name.isEmpty()) continue;
            for (var part : messages(report, 3)) {
                int present = 0, lessons = 0;
                for (int type : new int[]{2, 3}) {
                    for (var attendanceBlock : messages(part, type)) {
                        var stats = message(attendanceBlock, 2);
                        Double count = number(stats, 4), attended = number(stats, 2);
                        if (count != null && count > 0) {
                            lessons += count.intValue();
                            if (attended != null) present += attended.intValue();
                        }
                    }
                }
                var ratings = messages(part, 4);
                int partTerm = periodTerms.getOrDefault(periodKey(part), terms.getOrDefault(string(report, 1), 0));
                if (ratings.isEmpty() && isPhysicalEducation(name)) {
                    courses.add(new Course(string(report, 1), name, partTerm, null, null, null,
                        java.util.Collections.emptyList(), null, "", present, lessons));
                }
                for (var rating : ratings) {
                    var info = message(rating, 4);
                    if (info.isEmpty() && !isPhysicalEducation(name)) continue;
                    Double total = number(info, 2);
                    Double attendance = null;
                    var maxima = new HashMap<String, Double>();
                    for (var group : messages(rating, 2)) {
                        for (var type : messages(group, 2)) {
                            Double maximum = number(type, 4);
                            if (maximum != null) maxima.put(string(type, 1), maximum);
                        }
                    }
                    var earned = new HashMap<String, Double>();
                    double sum = 0;
                    boolean hasPoints = false;
                    for (var component : messages(info, 1)) {
                        Double points = number(component, 2);
                        if (points == null) continue;
                        hasPoints = true;
                        sum += points;
                        String category = string(component, 1);
                        earned.put(category, points);
                        if (ATTENDANCE.equals(category)) attendance = points;
                    }
                    if (total == null && hasPoints) total = sum;
                    int term = termByWorkPlan.getOrDefault(string(rating, 1), partTerm);
                    var categories = new ArrayList<Category>();
                    for (var category : CATEGORY_NAMES.entrySet()) {
                        String id = category.getKey();
                        if (earned.containsKey(id) || maxima.containsKey(id)) {
                            categories.add(new Category(category.getValue(), earned.getOrDefault(id, 0.0), maxima.get(id)));
                        }
                    }
                    Double threshold = null;
                    String thresholdName = "";
                    for (var border : messages(rating, 3)) {
                        Double required = number(border, 2);
                        String nameOfGrade = string(border, 3);
                        String label = nameOfGrade.toLowerCase(java.util.Locale.ROOT);
                        if (required != null && required > 0
                            && (label.equals("удовлетворительно") || label.equals("зачтено") || label.equals("зачёт") || label.equals("зачет"))) {
                            threshold = required;
                            thresholdName = label.equals("удовлетворительно") ? "тройки" : "зачёта";
                            break;
                        }
                    }
                    courses.add(new Course(string(report, 1), name, term, total, number(rating, 5),
                        attendance, categories, threshold, thresholdName, present, lessons));
                }
            }
        }
        return courses;
    }

    private static String periodKey(List<Field> part) throws IOException {
        var period = message(part, 1);
        String year = string(period, 1), term = string(period, 2);
        return year.isEmpty() || term.isEmpty() ? "" : year + ":" + term;
    }

    List<DailyMark> dailyMarks(java.time.LocalDate date) throws IOException {
        byte[] day = {8, (byte) ((date.getYear() & 127) | 128), (byte) (date.getYear() >>> 7),
            16, (byte) date.getMonthValue(), 24, (byte) date.getDayOfMonth()};
        byte[] payload = new byte[day.length + 2];
        payload[0] = 18;
        payload[1] = (byte) day.length;
        System.arraycopy(day, 0, payload, 2, day.length);
        return parseDailyMarks(fields(request("rtu_tc.attendance.api.LessonService/GetAvailableLessonsOfVisitingLogs", payload)));
    }

    static List<DailyMark> parseDailyMarks(List<Field> data) throws IOException {
        var marks = new ArrayList<DailyMark>();
        boolean recognized = data.isEmpty();
        for (int field : new int[]{1, 2}) {
            for (var entry : safeMessages(data, field)) {
                var lesson = safeMessage(entry, 3);
                var status = safeMessage(entry, 4);

                int type = switch (status.isEmpty() ? 0 : status.get(0).number()) {
                    case 1 -> 1;
                    case 2 -> 3;
                    case 3 -> 2;
                    default -> 0;
                };
                var discipline = safeMessage(lesson, 4);
                String subject = string(discipline, 2);
                String disciplineId = string(discipline, 1), lessonId = string(lesson, 1);
                Double start = number(safeMessage(lesson, 2), 1);
                if (!subject.isEmpty() && start != null && start > 1_500_000_000L && start < 4_102_444_800L) {
                    recognized = true;
                    if (status.isEmpty() || start > java.time.Instant.now().getEpochSecond() + 120) continue;
                    marks.add(new DailyMark(subject, start.longValue(), type,
                        disciplineId.matches(UUID) ? disciplineId : "", lessonId.matches(UUID) ? lessonId : "", lessonSubgroup(lesson), lessonTeacher(lesson)));
                }
            }
        }
        if (!recognized) throw new AttendanceFailure("format", 0, "day-entries");
        return marks;
    }

    record AttendanceEntry(long start, int type, String lessonId, String subgroup, String teacher) {}
    record Attendance(int present, int absent, int excused, int total, List<AttendanceEntry> entries,
                      int journals, boolean partial) {}
    static final class AttendanceFailure extends IOException {
        final String code;
        final int journals;
        final String stage;
        AttendanceFailure(String code, int journals, String stage) {
            this.code = code;
            this.journals = journals;
            this.stage = stage;
        }
    }
    record VisitingLogs(String student, List<String> ids) {}
    @FunctionalInterface interface JournalReader { byte[] read(String journal) throws IOException; }

    record AttendanceSummary(int present, int absent, int excused, int total) {}
    record AttendanceView(Attendance details, List<AttendanceSummary> summaries, int journals, String error) {}

    AttendanceView attendance(String discipline) throws IOException {
        if (discipline == null || !discipline.matches(UUID)) throw new AttendanceFailure("discipline", 0, "input");
        VisitingLogs logs;
        try {
            logs = cachedVisitingLogs();
        } catch (SignInRequired error) { throw error; }
        catch (IOException error) {
            throw new AttendanceFailure(error.getMessage() != null && error.getMessage().startsWith("Не") ? "format" : "network", 0, "journal-list");
        }
        if (logs.student().isEmpty() || logs.ids().isEmpty()) throw new AttendanceFailure("journals", 0, "journal-list");
        String student = logs.student();
        var ids = logs.ids();
        Attendance details = null;
        String error = "";
        try {
            if (ids.size() <= 1) {
                details = collectAttendance(ids, journal -> request(
                    "rtu_tc.attendance.api.AttendanceService/GetStudentAttendancesOfDisciplineInVisitingLog",
                    attendanceQuery(student, discipline, journal)));
            } else {
                var futures = new HashMap<String, java.util.concurrent.Future<byte[]>>();
                for (String journal : ids) {
                    futures.put(journal, JOURNAL_POOL.submit(() -> request(
                        "rtu_tc.attendance.api.AttendanceService/GetStudentAttendancesOfDisciplineInVisitingLog",
                        attendanceQuery(student, discipline, journal))));
                }
                details = collectAttendance(ids, journal -> unwrapJournalFuture(futures.get(journal)));
            }
        } catch (AttendanceFailure failure) {
            error = failure.code;
        }
        var summaries = new ArrayList<AttendanceSummary>();
        if (details == null || details.total() == 0) {
            if (ids.size() <= 1) {
                for (String journal : ids) {
                    try {
                        var payload = request("rtu_tc.attendance.api.AttendanceService/GetStudentAttendancesPrimaryInfoOfDiscipline",
                            attendanceQuery(student, discipline, journal));
                        var summary = attendanceSummary(fields(payload));
                        if (summary != null) summaries.add(summary);
                    } catch (SignInRequired failure) { throw failure; }
                    catch (IOException ignored) {}
                }
            } else {
                var futures = new ArrayList<java.util.concurrent.Future<byte[]>>(ids.size());
                for (String journal : ids) {
                    futures.add(JOURNAL_POOL.submit(() -> request(
                        "rtu_tc.attendance.api.AttendanceService/GetStudentAttendancesPrimaryInfoOfDiscipline",
                        attendanceQuery(student, discipline, journal))));
                }
                for (var future : futures) {
                    try {
                        var summary = attendanceSummary(fields(unwrapJournalFuture(future)));
                        if (summary != null) summaries.add(summary);
                    } catch (SignInRequired failure) { throw failure; }
                    catch (IOException ignored) {}
                }
            }
        }
        return new AttendanceView(details, summaries, ids.size(), error);
    }

    private static byte[] unwrapJournalFuture(java.util.concurrent.Future<byte[]> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } catch (java.util.concurrent.ExecutionException execution) {
            if (execution.getCause() instanceof IOException io) throw io;
            throw new IOException(execution.getCause());
        }
    }

    private static byte[] attendanceQuery(String student, String discipline, String journal) throws IOException {
        var query = new ByteArrayOutputStream();
        query.write(strings(1, List.of(student)));
        query.write(strings(2, List.of(discipline)));
        query.write(strings(3, List.of(journal)));
        return query.toByteArray();
    }

    static AttendanceSummary attendanceSummary(List<Field> data) {
        var direct = readAttendanceSummary(data);
        if (direct != null) return direct;
        for (var wrapped : safeMessages(data, 1)) {
            var summary = readAttendanceSummary(wrapped);
            if (summary != null) return summary;
        }
        return null;
    }

    private static AttendanceSummary readAttendanceSummary(List<Field> data) {
        var detailed = safeMessage(data, 3);
        if (!detailed.isEmpty()) {
            int accounted = intField(detailed, 1);
            int present = intField(detailed, 2);
            int excused = intField(detailed, 3);
            int total = intField(detailed, 4);
            if (accounted >= 0 && present >= 0 && excused >= 0 && total >= 0) {
                int denominator = Math.max(total, accounted);
                int absent = Math.max(0, accounted - present - excused);
                if (present + excused + absent > 0 && denominator > 0) {
                    return new AttendanceSummary(present, absent, excused, denominator);
                }
            }
        }
        var stats = safeMessage(data, 2);
        int[] counts = {0, 0, 0, 0, 0};
        for (var field : stats) {
            int key = field.number();
            if (key >= 1 && key <= 4 && field.value() instanceof Long value) {
                if (value < 0 || value > 100000) return null;
                counts[key] = value.intValue();
            }
        }
        int marked = counts[2] + counts[3] + counts[4];
        if (marked == 0 || marked > counts[1]) return null;
        return new AttendanceSummary(counts[2], counts[4], counts[3], counts[1]);
    }

    private static int intField(List<Field> data, int number) {
        for (var field : data) {
            if (field.number() == number && field.value() instanceof Long value) {
                if (value < 0 || value > 100000) return -1;
                return value.intValue();
            }
        }
        return 0;
    }

    private static VisitingLogs visitingLogs(List<Field> data) throws IOException {
        String student = studentId(data);
        var available = new LinkedHashSet<String>();
        if (!student.isEmpty()) {
            for (var entry : safeMessages(data, 1)) {
                String owner = string(entry, 4);
                String journal = string(safeMessage(entry, 1), 1);
                if ((owner.isEmpty() || owner.equals(student)) && journal.matches(UUID)) available.add(journal);
            }
            for (var entry : safeMessages(data, 2)) {
                String owner = string(safeMessage(entry, 1), 2);
                String journal = string(safeMessage(entry, 2), 1);
                if (owner.equals(student) && journal.matches(UUID)) available.add(journal);
            }
        }
        return new VisitingLogs(student, List.copyOf(available));
    }

    static Attendance collectAttendance(List<String> journals, JournalReader reader) throws IOException {
        var entries = new ArrayList<AttendanceEntry>();
        var identified = new HashMap<String, AttendanceEntry>();
        var conflicts = new LinkedHashSet<String>();
        boolean format = false, network = false;
        for (String journal : journals) {
            byte[] payload;
            try { payload = reader.read(journal); }
            catch (SignInRequired error) { throw error; }
            catch (IOException error) { network = true; continue; }
            try {
                var parsed = new ArrayList<AttendanceEntry>();
                var data = fields(payload);
                if (!data.isEmpty() && !readAttendanceRows(data, parsed, 0)) format = true;
                for (var entry : parsed) {
                    if (entry.lessonId().isEmpty()) entries.add(entry);
                    else {
                        var previous = identified.putIfAbsent(entry.lessonId(), entry);
                        if (previous != null && (previous.type() != entry.type() || previous.start() != entry.start())) {
                            conflicts.add(entry.lessonId());
                        }
                    }
                }
            } catch (IOException error) { format = true; }
        }
        for (String conflicting : conflicts) identified.remove(conflicting);
        entries.addAll(identified.values());
        boolean partial = format || network || !conflicts.isEmpty();
        if (entries.isEmpty() && partial) {
            throw new AttendanceFailure(format || !conflicts.isEmpty() ? "format" : "network", journals.size(), "journal-entries");
        }
        entries.sort(java.util.Comparator.comparingLong(AttendanceEntry::start).reversed());
        int present = 0, absent = 0, excused = 0;
        for (var entry : entries) {
            if (entry.type() == 3) present++;
            else if (entry.type() == 2) excused++;
            else if (entry.type() == 1) absent++;
        }
        return new Attendance(present, absent, excused, entries.size(), entries, journals.size(), partial);
    }

    static List<AttendanceEntry> attendanceEntries(List<Field> response) throws IOException {
        var entries = new ArrayList<AttendanceEntry>();
        if (response.isEmpty()) return entries;
        if (!readAttendanceRows(response, entries, 0)) throw new AttendanceFailure("format", 0, "journal-entries");
        return entries;
    }

    // Field 1 contains legacy attendance rows; current Pulse responses (lM) use field 4 (groupedAttendancesInfo).
    private static boolean readAttendanceRows(List<Field> response, List<AttendanceEntry> result, int depth) {
        if (response.isEmpty() || depth > 2) return false;
        long now = java.time.Instant.now().getEpochSecond();
        var grouped = safeMessages(response, 4);
        boolean hasModernFields = !grouped.isEmpty() || response.stream().anyMatch(f -> f.number() == 2 || f.number() == 3 || f.number() == 4);
        var rows = safeMessages(response, 1);
        if (rows.isEmpty() && hasModernFields) {
            return readGroupedAttendanceRows(grouped, result, now);
        }
        if (rows.isEmpty()) return false;
        boolean complete = rows.size() == response.stream().filter(field -> field.number() == 1).count();
        for (var row : rows) {
            var lesson = safeMessage(row, 2);
            Double seconds = number(safeMessage(lesson, 2), 1);
            var attendance = safeMessage(row, 1);
            if (seconds == null) {
                if (!lesson.isEmpty() || !readAttendanceRows(row, result, depth + 1)) complete = false;
                continue;
            }
            if (seconds < 1_500_000_000L || seconds > 4_102_444_800L) { complete = false; continue; }
            // A protobuf enum can be omitted when it has its default value, or gain new values.
            // Keep the dated lesson with an unknown status when the attendance message itself is valid.
            var markFields = safeMessages(row, 1);
            long markCount = row.stream().filter(field -> field.number() == 1).count();
            if (markCount == 0) continue;
            if (markCount != 1 || markFields.size() != 1) { complete = false; continue; }
            Double type = number(attendance, 2);
            int status = type != null && (type == 1 || type == 2 || type == 3) ? type.intValue() : 0;
            if (seconds > now + 120) continue;
            String lessonId = string(lesson, 1);
            result.add(new AttendanceEntry(seconds.longValue(), status, lessonId.matches(UUID) ? lessonId : "", lessonSubgroup(lesson), lessonTeacher(lesson)));
        }
        return complete;
    }

    private static boolean readGroupedAttendanceRows(List<List<Field>> grouped, List<AttendanceEntry> result, long now) {
        boolean complete = true;
        for (var group : grouped) {
            for (var item : safeMessages(group, 2)) {
                var lesson = safeMessage(item, 2);
                Double seconds = number(safeMessage(lesson, 2), 1);
                if (seconds == null || seconds < 1_500_000_000L || seconds > 4_102_444_800L) {
                    complete = false;
                    continue;
                }
                var attendance = safeMessage(item, 1);
                if (attendance.isEmpty()) continue;
                int status = attendanceTypeStatus(safeMessage(attendance, 7));
                if (seconds > now + 120) continue;
                String lessonId = string(lesson, 1);
                result.add(new AttendanceEntry(seconds.longValue(), status, lessonId.matches(UUID) ? lessonId : "", lessonSubgroup(lesson), lessonTeacher(lesson)));
            }
        }
        return complete;
    }

    private static int attendanceTypeStatus(List<Field> attendanceType) {
        if (attendanceType.isEmpty()) return 0;
        return switch (attendanceType.get(0).number()) {
            case 1 -> 1;
            case 2 -> 3;
            case 3 -> 2;
            default -> 0;
        };
    }

    private static String lessonTeacher(List<Field> lesson) {
        var teacher = safeMessage(lesson, 7);
        var names = new ArrayList<String>();
        for (int field : new int[]{3, 2, 4}) {
            String name = string(teacher, field);
            if (!name.isBlank() && name.length() <= 100 && name.codePoints().anyMatch(Character::isLetter)
                    && name.codePoints().noneMatch(code -> Character.isISOControl(code) || code == 0xfffd)) names.add(name);
        }
        return String.join(" ", names);
    }

    private static String lessonSubgroup(List<Field> lesson) {
        // Pulse lesson field 10 is a subgroup label; _M uses field 9 (subGroups), LU uses field 11 (subGroups).
        var match = java.util.regex.Pattern.compile("(?iu)^(?:(?:подгруппа|п/г)\\s*)?№?\\s*([0-9]{1,2})$")
            .matcher(string(lesson, 10));
        if (match.matches()) return Integer.toString(Integer.parseInt(match.group(1)));
        String fromGrouped = singleSubgroupNumber(lesson, 9);
        if (!fromGrouped.isEmpty()) return fromGrouped;
        return singleSubgroupNumber(lesson, 11);
    }

    private static String singleSubgroupNumber(List<Field> lesson, int fieldNumber) {
        var numbers = new LinkedHashSet<Integer>();
        for (var field : lesson) {
            if (field.number() != fieldNumber) continue;
            if (field.value() instanceof Long value) {
                if (value >= 1 && value <= 99) numbers.add(value.intValue());
            } else if (field.value() instanceof byte[] bytes) {
                var buffer = ByteBuffer.wrap(bytes);
                try {
                    while (buffer.hasRemaining()) {
                        long v = varint(buffer);
                        if (v >= 1 && v <= 99) numbers.add((int) v);
                    }
                } catch (IOException ignored) {}
            }
        }
        return numbers.size() == 1 ? Integer.toString(numbers.iterator().next()) : "";
    }

    private static List<List<Field>> safeMessages(List<Field> data, int field) {
        var result = new ArrayList<List<Field>>();
        for (var entry : data) if (entry.number() == field && entry.value() instanceof byte[] bytes) {
            try { result.add(fields(bytes)); } catch (IOException ignored) {}
        }
        return result;
    }

    private static List<Field> safeMessage(List<Field> data, int field) {
        var candidates = safeMessages(data, field);
        return candidates.isEmpty() ? List.of() : candidates.get(0);
    }

    record AttendanceApproval(boolean approved, int reason, String lessonId) {}

    static String attendanceToken(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 2048) return null;
        try {
            var uri = new java.net.URI(trimmed);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) return null;
            int port = uri.getPort();
            if (port != -1 && port != 443) return null;
            String host = uri.getHost();
            if (host == null) return null;
            String lowerHost = host.toLowerCase(java.util.Locale.ROOT);
            if (!"pulse.mirea.ru".equals(lowerHost) && !"attendance-app.mirea.ru".equals(lowerHost)) return null;
            String path = uri.getRawPath();
            if (path == null || path.contains("..") || path.contains("\\")) return null;
            for (int i = 0; i < path.length(); i++) {
                if (Character.isISOControl(path.charAt(i))) return null;
            }
            String query = uri.getRawQuery();
            if (query == null || query.isEmpty()) return null;
            String token = null;
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                String key = eq >= 0 ? pair.substring(0, eq) : pair;
                String value = eq >= 0 ? pair.substring(eq + 1) : "";
                if ("participationToken".equals(key) && !value.isEmpty()) return null;
                if ("token".equals(key) && token == null) {
                    token = decodeQueryComponent(value).trim();
                }
            }
            return token != null && token.matches("[A-Za-z0-9._~+/=-]{6,256}") ? token : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String decodeQueryComponent(String raw) {
        if (!raw.contains("%")) return raw;
        return java.net.URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    static AttendanceApproval parseAttendanceApproval(List<Field> result) throws IOException {
        for (Field field : result) {
            if (field.number() == 2 && field.value() instanceof byte[] bytes) {
                return new AttendanceApproval(true, 0, string(fields(bytes), 1));
            }
        }
        for (Field field : result) {
            if (field.number() == 1 && field.value() instanceof byte[] bytes) {
                Double reason = number(fields(bytes), 1);
                return new AttendanceApproval(false, reason == null ? 0 : reason.intValue(), "");
            }
        }
        throw new IOException("МИРЭА не подтвердила отметку");
    }

    AttendanceApproval approveAttendance(String token) throws IOException {
        byte[] response = request("rtu_tc.attendance.api.AttendanceService/SelfApproveAttendanceThroughQRCode",
            strings(1, java.util.Collections.singletonList(token)));
        return parseAttendanceApproval(fields(response));
    }

    boolean markAttendance(String token) throws IOException {
        return approveAttendance(token).approved();
    }

    private static String studentId(List<Field> response) throws IOException {
        for (var entry : safeMessages(response, 1)) {
            String id = string(entry, 4);
            if (id.matches(UUID)) return id;
        }
        for (var entry : safeMessages(response, 2)) {
            String id = string(safeMessage(entry, 1), 2);
            if (id.matches(UUID)) return id;
        }
        return "";
    }

    private byte[] request(String method, byte[] payload) throws IOException {
        var connection = (HttpsURLConnection) new URL(ORIGIN + "/" + method).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/grpc-web+proto");
            connection.setRequestProperty("Accept", "application/grpc-web+proto");
            connection.setRequestProperty("x-grpc-web", "1");
            connection.setRequestProperty("x-requested-with", "XMLHttpRequest");
            connection.setRequestProperty("Origin", ORIGIN);
            connection.setRequestProperty("Referer", ORIGIN + "/");
            connection.setRequestProperty("pulse-app-type", "pulse-app");
            connection.setRequestProperty("pulse-app-version", "1.10.1+11653");
            connection.setRequestProperty("Cookie", cookie);
            connection.setFixedLengthStreamingMode(payload.length + 5);
            try (var out = new DataOutputStream(connection.getOutputStream())) {
                out.writeByte(0);
                out.writeInt(payload.length);
                out.write(payload);
            }
            int status = connection.getResponseCode();
            if (status == 401 || (status >= 300 && status < 400)) throw new SignInRequired();
            if (status != 200) throw new IOException("МИРЭА вернула ошибку " + status);
            String headerStatus = connection.getHeaderField("grpc-status");
            try (var in = new DataInputStream(connection.getInputStream())) {
                byte[] result = null;
                int flags;
                while ((flags = in.read()) != -1) {
                    int length = in.readInt();
                    if (length < 0 || length > 8 * 1024 * 1024) throw new IOException("Некорректный ответ МИРЭА");
                    byte[] bytes = new byte[length];
                    in.readFully(bytes);
                    if (flags == 0) result = bytes;
                    else if (flags == 128) {
                        for (String line : new String(bytes, StandardCharsets.US_ASCII).split("\\r?\\n")) {
                            if (line.regionMatches(true, 0, "grpc-status:", 0, 12)) headerStatus = line.substring(12).trim();
                        }
                    } else throw new IOException("Неизвестный формат ответа МИРЭА");
                }
                if ("16".equals(headerStatus) || "7".equals(headerStatus)) throw new SignInRequired();
                if (result == null || (headerStatus != null && !"0".equals(headerStatus)))
                    throw new IOException("МИРЭА не обработала запрос");
                return result;
            }
        } finally {
            connection.disconnect();
        }
    }

    static List<Field> fields(byte[] bytes) throws IOException {
        var buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        var result = new ArrayList<Field>();
        while (buffer.hasRemaining()) {
            long key = varint(buffer);
            int number = (int) (key >>> 3);
            if (number == 0) throw new IOException("Неверный формат данных МИРЭА");
            switch ((int) key & 7) {
                case 0 -> result.add(new Field(number, varint(buffer)));
                case 1 -> {
                    if (buffer.remaining() < 8) throw new IOException("Неполный ответ МИРЭА");
                    result.add(new Field(number, buffer.getDouble()));
                }
                case 2 -> {
                    long length = varint(buffer);
                    if (length < 0 || length > buffer.remaining()) throw new IOException("Неполный ответ МИРЭА");
                    byte[] value = new byte[(int) length];
                    buffer.get(value);
                    result.add(new Field(number, value));
                }
                case 5 -> {
                    if (buffer.remaining() < 4) throw new IOException("Неполный ответ МИРЭА");
                    result.add(new Field(number, buffer.getFloat()));
                }
                default -> throw new IOException("Неверный формат данных МИРЭА");
            }
        }
        return result;
    }

    private static long varint(ByteBuffer buffer) throws IOException {
        long value = 0;
        for (int shift = 0; buffer.hasRemaining() && shift < 64; shift += 7) {
            int next = buffer.get() & 255;
            value |= (long) (next & 127) << shift;
            if (next < 128) return value;
        }
        throw new IOException("Неполный ответ МИРЭА");
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        while (value >= 128) {
            out.write((value & 127) | 128);
            value >>>= 7;
        }
        out.write(value);
    }

    private static byte[] strings(int field, Iterable<String> values) {
        var out = new ByteArrayOutputStream();
        for (String value : values) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            writeVarint(out, field << 3 | 2);
            writeVarint(out, bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        return out.toByteArray();
    }

    private static List<List<Field>> messages(List<Field> fields, int number) throws IOException {
        var result = new ArrayList<List<Field>>();
        for (Field field : fields) if (field.number() == number && field.value() instanceof byte[] bytes) result.add(fields(bytes));
        return result;
    }

    private static List<Field> message(List<Field> fields, int number) throws IOException {
        for (Field field : fields) if (field.number() == number && field.value() instanceof byte[] bytes) return fields(bytes);
        return java.util.Collections.emptyList();
    }

    private static String string(List<Field> fields, int number) {
        for (Field field : fields) if (field.number() == number && field.value() instanceof byte[] bytes)
            return new String(bytes, StandardCharsets.UTF_8).trim();
        return "";
    }

    private static Double number(List<Field> fields, int number) {
        for (Field field : fields) if (field.number() == number && field.value() instanceof Number value)
            return Double.isFinite(value.doubleValue()) ? value.doubleValue() : null;
        return null;
    }
}
