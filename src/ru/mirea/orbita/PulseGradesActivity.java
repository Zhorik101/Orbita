package ru.mirea.orbita;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;

public final class PulseGradesActivity extends Activity {
    private static final Uri PULSE = Uri.parse(MireaAcademicApi.ORIGIN);
    private final java.util.concurrent.ExecutorService network = Executors.newSingleThreadExecutor();
    private LinearLayout body;
    private WebView loginWeb;
    private Uri attendanceLink;
    private boolean accountScreen, attendanceInFlight, attendanceSent;
    private CustomColors.ThemePalette palette;
    private int background, foreground, accent, onAccent, panel, edge, muted;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        attendanceLink = isAttendanceLink(getIntent().getData()) ? getIntent().getData() : null;
        accountScreen = getIntent().getBooleanExtra("account", false);
        palette = CustomColors.ThemePalette.resolve(getIntent(), getSharedPreferences("orbita", MODE_PRIVATE));
        background = palette.bg;
        foreground = palette.text;
        accent = palette.accent;
        onAccent = palette.onAccent;
        panel = palette.glassEnabled() ? palette.surface : palette.panel;
        edge = palette.edge;
        muted = palette.muted;
        boolean light = !palette.dark;
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        getWindow().getDecorView().setSystemUiVisibility(light
            ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(background);
        Button back = button("‹", this::finish);
        back.setTextSize(22);
        back.setTextColor(foreground);
        back.setContentDescription("Назад");
        var toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(8), dp(6), dp(16), dp(6));
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(50)));
        toolbar.addView(label(attendanceLink != null ? "Посещение" : accountScreen ? "Учётная запись МИРЭА" : "Баллы БРС", 20, true));
        root.addView(toolbar);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        attendanceSent = savedInstanceState != null && savedInstanceState.getBoolean("attendanceSent");
        if (attendanceLink != null && attendanceSent) {
            message("Запрос на отметку уже отправлялся. Проверь журнал посещений.", "Закрыть", this::finish);
        } else {
            showContent();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("attendanceSent", attendanceSent);
    }

    private void showContent() {
        String cookie = session();
        if (!hasSession(cookie)) {
            showSignIn("Войди через МИРЭА, чтобы получить данные своего аккаунта.");
            return;
        }
        if (attendanceLink != null) {
            submitAttendance(cookie);
        } else if (accountScreen) {
            message("Сессия МИРЭА доступна на этом устройстве.", "Готово", this::finish);
        } else {
            loadGrades(cookie);
        }
    }

    private String session() {
        String value = CookieManager.getInstance().getCookie(MireaAcademicApi.ORIGIN + "/");
        return value == null ? "" : value;
    }

    static boolean hasSession(String cookie) {
        for (String item : cookie.split(";")) {
            if (item.trim().matches("Pulse\\.Auth\\.Cookie(?:C[0-9]+)?=.+")) return true;
        }
        return false;
    }

    private void showSignIn(String reason) {
        message(reason, "Войти через МИРЭА", this::startSignIn);
    }

    private void startSignIn() {
        clearBody();
        TextView status = label("Открываем вход МИРЭА…", 15, false);
        status.setPadding(dp(20), dp(15), dp(20), dp(15));
        body.addView(status);
        loginWeb = new WebView(this);
        loginWeb.getSettings().setJavaScriptEnabled(true);
        loginWeb.getSettings().setDomStorageEnabled(true);
        loginWeb.getSettings().setAllowFileAccess(false);
        loginWeb.getSettings().setAllowContentAccess(false);
        loginWeb.setVisibility(View.INVISIBLE);
        loginWeb.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return request.isForMainFrame() && !isUniversityOrigin(request.getUrl());
            }

            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                // Only the university's login form is visible. The callback is handled internally.
                boolean form = !PULSE.getHost().equals(Uri.parse(url).getHost()) && isUniversityOrigin(Uri.parse(url));
                view.setVisibility(form ? View.VISIBLE : View.INVISIBLE);
                status.setVisibility(form ? View.GONE : View.VISIBLE);
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view != loginWeb || !PULSE.getHost().equals(Uri.parse(url).getHost())) return;
                if (hasSession(session())) {
                    CookieManager.getInstance().flush();
                    showContent();
                } else if ("/".equals(Uri.parse(url).getPath())) {
                    showSignIn("Вход не завершился. Попробуй снова.");
                }
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && view == loginWeb) showSignIn("Не удалось открыть вход МИРЭА.");
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse error) {
                if (request.isForMainFrame() && view == loginWeb) showSignIn("МИРЭА вернула ошибку входа " + error.getStatusCode() + ".");
            }
        });
        body.addView(loginWeb, new LinearLayout.LayoutParams(-1, 0, 1));
        String loginUrl = PULSE.buildUpon().path("/api/auth/login")
            .appendQueryParameter("redirectUri", MireaAcademicApi.ORIGIN + "/")
            .appendQueryParameter("rememberMe", "True").build().toString();
        loginWeb.loadUrl(loginUrl);
    }

    private void loadGrades(String cookie) {
        message("Загружаем баллы…", null, null);
        network.execute(() -> {
            try {
                List<MireaAcademicApi.Course> courses = new MireaAcademicApi(cookie).grades();
                onScreen(() -> showGrades(courses));
            } catch (MireaAcademicApi.SignInRequired error) {
                onScreen(() -> showSignIn("Для загрузки баллов нужно войти заново."));
            } catch (Exception error) {
                onScreen(() -> message(failure(error), "Повторить", this::showContent));
            }
        });
    }

    private void submitAttendance(String cookie) {
        if (attendanceInFlight) return;
        var connectivity = getSystemService(android.net.ConnectivityManager.class);
        if (connectivity != null && connectivity.getActiveNetwork() == null) {
            message("Нет сети. QR ещё не отправлен.", "Повторить", () -> submitAttendance(session()));
            return;
        }
        attendanceInFlight = true;
        message("Отправляем личную отметку…", null, null);
        String token = MireaAcademicApi.attendanceToken(attendanceLink == null ? null : attendanceLink.toString());
        if (token == null) {
            attendanceInFlight = false;
            message("Не удалось прочитать токен посещения из QR-кода.", "Закрыть", this::finish);
            return;
        }
        attendanceSent = true;
        network.execute(() -> {
            try {
                var approval = new MireaAcademicApi(cookie).approveAttendance(token);
                if (approval.approved()) getSharedPreferences("orbita", MODE_PRIVATE).edit()
                    .putLong("mirea_attendance_revision", System.currentTimeMillis()).apply();
                onScreen(() -> {
                    attendanceInFlight = false;
                    if (approval.approved()) {
                        message("Посещение отмечено.", "Закрыть", this::finish);
                    } else {
                        String reason = notYetMessage(approval.reason());
                        if (approval.reason() == 2) {
                            message(reason, "Повторить", () -> submitAttendance(session()));
                        } else {
                            message(reason, "Закрыть", this::finish);
                        }
                    }
                });
            } catch (MireaAcademicApi.SignInRequired error) {
                onScreen(() -> {
                    attendanceInFlight = false;
                    showSignIn("Для отметки нужно войти в МИРЭА.");
                });
            } catch (Exception error) {
                onScreen(() -> {
                    attendanceInFlight = false;
                    message("Ответ об отметке не получен. Проверь журнал посещений или повтори попытку.", "Повторить", () -> submitAttendance(session()));
                });
            }
        });
    }

    private static String notYetMessage(int reason) {
        return switch (reason) {
            case 1 -> "Код устарел или недействителен. Отсканируй свежий QR-код.";
            case 2 -> "Ожидание подтверждения от преподавателя. Повтори через пару секунд.";
            case 3 -> "По данным системы учёта посещений ты не записан на это занятие.";
            case 4 -> "Данное занятие находится в архиве.";
            case 5 -> "Не зафиксирован проход через турникет СКУД.";
            case 6 -> "Невозможно отметиться: зафиксировано уважительное отсутствие.";
            case 7 -> "Невозможно отметиться: зафиксировано нарушение распорядка.";
            default -> "МИРЭА не подтвердила отметку. Проверь, что код ещё действует.";
        };
    }

    private static String failure(Exception error) {
        if (error instanceof java.net.SocketTimeoutException) return "МИРЭА не ответила вовремя.";
        String message = error.getMessage();
        if (message != null && message.startsWith("МИРЭА ")) return message;
        return "Не удалось получить ответ МИРЭА.";
    }

    private void showGrades(List<MireaAcademicApi.Course> courses) {
        if (courses.isEmpty()) {
            message("МИРЭА пока не вернула баллы по дисциплинам.", "Обновить", this::showContent);
            return;
        }
        int term = courses.stream().mapToInt(MireaAcademicApi.Course::term).max().orElse(0);
        clearBody();
        var scroll = new ScrollView(this);
        var list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18), dp(10), dp(18), dp(20));
        if (term > 0) list.addView(label(term + " семестр", 16, true));
        list.addView(button("Обновить баллы", this::showContent));
        NumberFormat numbers = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU"));
        numbers.setMaximumFractionDigits(2);
        courses.stream().filter(course -> term == 0 || course.term() == term)
            .sorted(java.util.Comparator.comparing(MireaAcademicApi.Course::name))
            .forEach(course -> {
                var card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(18), dp(15), dp(18), dp(15));
                GradientDrawable shape = new GradientDrawable();
                shape.setCornerRadius(dp(22));
                shape.setColor(panel);
                shape.setStroke(dp(1), edge);
                card.setBackground(shape);
                card.addView(label(course.name(), 16, true));
                String points = course.total() == null ? "Баллы ещё не выставлены" : numbers.format(course.total()) + " балла";
                if (course.total() != null && course.maximum() != null) points = numbers.format(course.total()) + " из " + numbers.format(course.maximum());
                TextView score = label(points, 23, true);
                score.setTextColor(accent);
                score.setPadding(0, dp(8), 0, 0);
                card.addView(score);
                if (course.attendance() != null) {
                    TextView att = label("За посещение: " + numbers.format(course.attendance()), 13, false);
                    att.setTextColor(muted);
                    att.setPadding(0, dp(4), 0, 0);
                    card.addView(att);
                }
                var position = new LinearLayout.LayoutParams(-1, -2);
                position.bottomMargin = dp(10);
                list.addView(card, position);
            });
        scroll.addView(list);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
    }

    private void message(String text, String action, Runnable next) {
        clearBody();
        var box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(20));
        var card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(24));
        cardBg.setColor(panel);
        cardBg.setStroke(dp(1), edge);
        card.setBackground(cardBg);
        TextView msg = label(text, 16, false);
        msg.setLineSpacing(0, 1.25f);
        card.addView(msg);
        if (next != null) {
            Button cta = primaryButton(action, next);
            var lp = new LinearLayout.LayoutParams(-1, dp(48));
            lp.topMargin = dp(16);
            card.addView(cta, lp);
        }
        box.addView(card);
        body.addView(box);
    }

    private Button primaryButton(String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(onAccent);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(16));
        shape.setColor(accent);
        button.setBackground(shape);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void clearBody() {
        WebView previous = loginWeb;
        loginWeb = null;
        body.removeAllViews();
        if (previous != null) {
            previous.stopLoading();
            previous.destroy();
        }
    }

    private void onScreen(Runnable update) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) update.run();
        });
    }

    private Button button(String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(accent);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private TextView label(String text, int size, boolean bold) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(foreground);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    static boolean isAttendanceLink(Uri url) {
        return url != null && MireaAcademicApi.attendanceToken(url.toString()) != null;
    }

    private static boolean isUniversityOrigin(Uri url) {
        if (url == null || !"https".equalsIgnoreCase(url.getScheme()) || url.getUserInfo() != null) return false;
        int port = url.getPort();
        if (port != -1 && port != 443) return false;
        String host = url.getHost();
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return PULSE.getHost().equals(lower) || "attendance-app.mirea.ru".equals(lower)
            || "login.mirea.ru".equals(lower) || "sso.mirea.ru".equals(lower);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        clearBody();
        network.shutdownNow();
        super.onDestroy();
    }
}
