package ru.mirea.orbita;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.List;

public class MireaAttendanceTest {
    private static final byte[] EMPTY = {};
    private static final long START = Instant.parse("2025-11-25T08:00:00Z").getEpochSecond();

    public static void main(String[] args) throws IOException {
        byte[] present = message(1, concat(message(1, number(2, 3)), message(2, message(2, number(1, START)))));
        byte[] absent = message(1, concat(message(1, number(2, 1)), message(2, message(2, number(1, START)))));
        byte[] wrapped = message(1, absent);
        var all = MireaAcademicApi.collectAttendance(List.of("empty", "plain", "wrapped"), journal -> switch (journal) {
            case "plain" -> present;
            case "wrapped" -> wrapped;
            default -> EMPTY;
        });
        check(all.total() == 2 && all.present() == 1 && all.absent() == 1 && all.journals() == 3);
        check(MireaAcademicApi.collectAttendance(List.of("empty"), id -> EMPTY).total() == 0);
        var partial = MireaAcademicApi.collectAttendance(List.of("ok", "broken"), id -> id.equals("ok") ? present : number(8, 4));
        check(partial.partial() && partial.total() == 1);
        var mixed = MireaAcademicApi.collectAttendance(List.of("mixed"), id -> concat(message(1, number(8, 4)), present));
        check(mixed.partial() && mixed.present() == 1);
        var networkPartial = MireaAcademicApi.collectAttendance(List.of("ok", "offline"), id -> {
            if (id.equals("offline")) throw new IOException();
            return present;
        });
        check(networkPartial.partial() && networkPartial.present() == 1);
        expectFailure("format", () -> MireaAcademicApi.collectAttendance(List.of("a", "b"), id -> id.equals("a") ? EMPTY : number(8, 4)));
        expectFailure("network", () -> MireaAcademicApi.collectAttendance(List.of("a"), id -> { throw new IOException(); }));
        check(MireaAcademicApi.collectAttendance(List.of("a"), id -> wrapped).absent() == 1);
        byte[] unknown = message(1, concat(message(1, number(2, 9)), message(2, message(2, number(1, START)))));
        byte[] defaultMark = message(1, concat(message(1, EMPTY), message(2, message(2, number(1, START)))));
        var mixedStatuses = MireaAcademicApi.collectAttendance(List.of("a"), id -> concat(unknown, defaultMark, present));
        check(mixedStatuses.total() == 3 && mixedStatuses.present() == 1 && mixedStatuses.absent() == 0 && !mixedStatuses.partial());
        byte[] unmarked = message(1, message(2, message(2, number(1, START))));
        check(MireaAcademicApi.collectAttendance(List.of("a"), id -> unmarked).total() == 0);
        byte[] stats = message(2, concat(number(1, 18), number(2, 9), number(3, 2), number(4, 5)));
        var summary = MireaAcademicApi.attendanceSummary(MireaAcademicApi.fields(message(1, stats)));
        check(summary.present() == 9 && summary.absent() == 5 && summary.total() == 18);
        check(MireaAcademicApi.attendanceSummary(MireaAcademicApi.fields(message(2, number(1, 3)))) == null);
        byte[] dailyLesson = concat(message(10, "Подгруппа № 2".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
            message(7, concat(message(2, "Анна".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                message(3, "Иванова".getBytes(java.nio.charset.StandardCharsets.UTF_8)))),
            message(2, number(1, START)), message(4,
            message(2, "Философия".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        var daily = MireaAcademicApi.parseDailyMarks(MireaAcademicApi.fields(
            message(1, concat(message(3, dailyLesson), message(4, number(2, 1))))));
        check(daily.size() == 1 && daily.get(0).type() == 3 && daily.get(0).start() == START && daily.get(0).subgroup().equals("2") && daily.get(0).teacher().equals("Иванова Анна"));
        String uuid = "12345678-1234-1234-1234-123456789abc";
        check(uuid.equals(MireaAcademicApi.attendanceToken("https://pulse.mirea.ru/selfapprove?token=" + uuid)));
        check(uuid.equals(MireaAcademicApi.attendanceToken("  https://pulse.mirea.ru/lessons/visiting-logs/selfapprove?token=" + uuid + "  ")));
        check(uuid.equals(MireaAcademicApi.attendanceToken("https://attendance-app.mirea.ru/lessons/visiting-logs/selfapprove/?source=qr&token=" + uuid + "#top")));
        check("abc_DEF-123456".equals(MireaAcademicApi.attendanceToken("HTTPS://PULSE.MIREA.RU/selfapprove?token=abc_DEF-123456")));
        check(MireaAcademicApi.attendanceToken("https://pulse.mirea.ru/services/competency_graph/event/scan?participationToken=" + uuid + "&token=" + uuid) == null);
        check(MireaAcademicApi.attendanceToken("http://pulse.mirea.ru/selfapprove?token=" + uuid) == null);
        check(MireaAcademicApi.attendanceToken("https://evil.example/selfapprove?token=" + uuid) == null);
        check(MireaAcademicApi.attendanceToken("https://user@pulse.mirea.ru/selfapprove?token=" + uuid) == null);
        var approved = MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(
            message(2, message(1, uuid.getBytes(java.nio.charset.StandardCharsets.UTF_8)))));
        check(approved.approved() && uuid.equals(approved.lessonId()));
        var approvedEmpty = MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(message(2, EMPTY)));
        check(approvedEmpty.approved() && approvedEmpty.lessonId().isEmpty());
        var incorrectToken = MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(
            message(1, number(1, 1))));
        check(!incorrectToken.approved() && incorrectToken.reason() == 1);
        var unknownNotYet = MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(message(1, EMPTY)));
        check(!unknownNotYet.approved() && unknownNotYet.reason() == 0);
        var acsDenied = MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(
            message(1, number(1, 5))));
        check(!acsDenied.approved() && acsDenied.reason() == 5);
        try {
            MireaAcademicApi.parseAttendanceApproval(MireaAcademicApi.fields(EMPTY));
            throw new AssertionError("Expected IOException for empty approval response");
        } catch (IOException expected) {}

        // Live Pulse lM (groupedAttendancesInfo) + Gj (detailedAccountedAttendances) schemas
        byte[] lmLesson1 = concat(
            message(1, uuid.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
            message(2, number(1, START)),
            number(9, 2),
            message(10, message(2, "Практика".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
        );
        byte[] lmLesson2 = concat(
            message(2, number(1, START + 5400)),
            message(9, concat(varint(1), varint(2)))
        );
        byte[] lmEntryPresent = concat(
            message(1, message(7, message(2, EMPTY))),
            message(2, lmLesson1)
        );
        byte[] lmEntryAbsent = concat(
            message(1, message(7, message(1, EMPTY))),
            message(2, lmLesson2)
        );
        byte[] lmEntryExcused = concat(
            message(1, message(7, message(3, EMPTY))),
            message(2, message(2, number(1, START + 10800)))
        );
        byte[] lmPayload = concat(
            message(3, number(2, 6)),
            message(4, concat(message(2, lmEntryPresent), message(2, lmEntryAbsent), message(2, lmEntryExcused)))
        );
        var lmAttendance = MireaAcademicApi.collectAttendance(List.of("j1"), id -> lmPayload);
        check(!lmAttendance.partial() && lmAttendance.total() == 3
            && lmAttendance.present() == 1 && lmAttendance.absent() == 1 && lmAttendance.excused() == 1);
        check("2".equals(lmAttendance.entries().stream().filter(e -> e.type() == 3).findFirst().orElseThrow().subgroup()));
        check("".equals(lmAttendance.entries().stream().filter(e -> e.type() == 1).findFirst().orElseThrow().subgroup()));
        var lmEmpty = MireaAcademicApi.collectAttendance(List.of("j1"), id -> message(3, number(2, 4)));
        check(!lmEmpty.partial() && lmEmpty.total() == 0);
        byte[] gjPayload = message(3, concat(number(1, 5), number(2, 3), number(3, 1), number(4, 12)));
        var gjSummary = MireaAcademicApi.attendanceSummary(MireaAcademicApi.fields(gjPayload));
        check(gjSummary != null && gjSummary.present() == 3 && gjSummary.excused() == 1
            && gjSummary.absent() == 1 && gjSummary.total() == 12);

        System.out.println("PASS attendance journals, nesting, confirmed empty, parse/network failures, QR links and approval decoding");
    }

    @FunctionalInterface interface Run { void run() throws IOException; }
    private static void expectFailure(String code, Run run) throws IOException {
        try { run.run(); throw new AssertionError("Expected attendance error " + code); }
        catch (MireaAcademicApi.AttendanceFailure failure) { check(code.equals(failure.code)); }
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static byte[] message(int field, byte[] data) throws IOException {
        return concat(varint(field << 3 | 2), varint(data.length), data);
    }
    private static byte[] number(int field, long data) throws IOException {
        return concat(varint(field << 3), varint(data));
    }
    private static byte[] concat(byte[]... items) throws IOException {
        var output = new ByteArrayOutputStream();
        for (byte[] item : items) output.write(item);
        return output.toByteArray();
    }
    private static byte[] varint(long value) {
        var output = new ByteArrayOutputStream();
        while (value > 127) {
            output.write((int) value | 128);
            value >>>= 7;
        }
        output.write((int) value);
        return output.toByteArray();
    }
}
