package ru.mirea.orbita;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SdoPortalActivity extends Activity {
    static final int REQUEST = 764;
    private static final int SAVE_FILE = 765;
    private static final ExecutorService DOWNLOADS = Executors.newSingleThreadExecutor();
    private static boolean isolated;
    private WebView portal;
    private TextView status;
    private Button bookmark, cancel;
    private volatile boolean cancelled;
    private File pendingFile;
    private boolean transferring;
    private String startUrl, downloadId;
    private boolean mainPageFailed, automaticSync;
    private int navigationVersion;
    private record SyncPage(String url, String course) {}
    private final java.util.ArrayDeque<SyncPage> syncQueue = new java.util.ArrayDeque<>();
    private final java.util.HashSet<String> queued = new java.util.HashSet<>();
    private final org.json.JSONArray syncResults = new org.json.JSONArray();
    private SyncPage syncPage;
    private int visited, skipped, resultSize, foundCourses;
    private String previousSnapshot;
    private int snapshotVersion = -1, stableReads;
    private final java.util.LinkedHashMap<String,org.json.JSONObject> observedFiles=new java.util.LinkedHashMap<>();
    private final java.util.HashSet<String> foundFiles=new java.util.HashSet<>();
    private final java.util.HashSet<String> retriedUrls=new java.util.HashSet<>();
    private final java.util.ArrayList<SyncPage> retryPages = new java.util.ArrayList<>();
    private boolean batch, pausedForAuth;
    private SyncPage pausedSyncPage;
    private int surface, foreground, control, accent, onAccent, edge, muted;
    private CustomColors.ThemePalette palette;
    private android.widget.ProgressBar progress;
    private View retry;
    private static final int MAX_SYNC_PAGES = 500;
    private static final int MAX_SYNC_RESULT = 1_500_000;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        automaticSync = getIntent().getBooleanExtra("sync",false);
        startUrl = getIntent().getStringExtra("url");
        downloadId = getIntent().getStringExtra("sdoDownloadId");
        if (downloadId == null) downloadId = "";
        if (!downloadId.isEmpty()) setResult(RESULT_CANCELED,new Intent().putExtra("sdoDownloadId",downloadId));
        batch = automaticSync && ("https://online-edu.mirea.ru/my/courses.php".equals(startUrl)
            || startUrl.contains("/course/view.php?"));
        if (batch) restoreSyncQueue(getIntent().getStringExtra("sdoResume"));
        if (!SdoPortalLinks.portal(startUrl)) startUrl = SdoPortalLinks.HOME;
        if (Build.VERSION.SDK_INT < 28) { openBrowser(startUrl); finish(); return; }
        if (!isolated) {
            WebView.setDataDirectorySuffix("mirea_sdo");
            isolated = true;
        }
        if (saved != null) {
            String pending = saved.getString("sdoPortalTemp", "");
            if (pending.matches("sdo-portal-[0-9]+\\.part")) pendingFile = new File(stagingFolder(), pending);
        }

        palette = CustomColors.ThemePalette.resolve(getIntent(), getSharedPreferences("orbita", MODE_PRIVATE));
        surface = palette.bg;
        foreground = palette.text;
        control = palette.glassEnabled() ? palette.surface : palette.panel;
        accent = palette.accent;
        onAccent = palette.onAccent;
        edge = palette.edge;
        muted = palette.muted;
        getWindow().setStatusBarColor(surface);
        getWindow().setNavigationBarColor(surface);
        getWindow().getDecorView().setSystemUiVisibility(palette.dark ? 0
            : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        var root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(surface);
        var bar = new LinearLayout(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12),dp(8),dp(12),dp(8));
        bar.addView(button("Назад", v -> goBack()));
        var heading = new TextView(this);
        heading.setText(downloadId.isEmpty() ? "СДО МИРЭА" : "Загрузка файла");
        heading.setTextSize(18);
        heading.setTextColor(foreground);
        heading.setPadding(dp(12),0,0,0);
        bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        bookmark = button("Сохранить ссылку", v -> saveBookmark());
        var menu = button("Меню", v -> showMenu(v));
        bar.addView(menu);
        root.addView(bar);

        var panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16),dp(8),dp(16),dp(12));
        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(foreground);
        status.setPadding(0,dp(8),0,dp(12));
        status.setVisibility(View.GONE);
        panel.addView(status);
        progress = new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        panel.addView(progress,new LinearLayout.LayoutParams(-1,dp(8)));
        cancel = button("Отменить загрузку", v -> { cancelled = true; showStatus("Отменяем загрузку…"); });
        cancel.setVisibility(View.GONE);
        panel.addView(cancel);
        retry = button("Повторить", v -> beginDownload());
        retry.setVisibility(View.GONE);
        panel.addView(retry);
        var login = button("Открыть СДО и войти", v -> {
            portal.setVisibility(View.VISIBLE);
            portal.loadUrl(SdoPortalLinks.HOME);
            showStatus("После входа нажми «Повторить».");
        });
        login.setVisibility(downloadId.isEmpty() ? View.GONE : View.VISIBLE);
        panel.addView(login);
        root.addView(panel);
        if (batch) root.addView(button("Завершить и сохранить найденное", v -> finishSync()));
        portal = new WebView(this);
        WebSettings settings = portal.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(portal, false);
        portal.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request.isForMainFrame() && !SdoPortalLinks.trusted(request.getUrl().toString())) {
                    return new WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
                }
                return null;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!request.isForMainFrame()) return !SdoPortalLinks.trusted(request.getUrl().toString());
                String url = request.getUrl().toString();
                if (!downloadId.isEmpty() && SdoPortalLinks.directFile(url)) {
                    download(url,view.getSettings().getUserAgentString(),null);
                    return true;
                }
                if (SdoPortalLinks.trusted(url)) return false;
                if ("https".equalsIgnoreCase(request.getUrl().getScheme()) && request.hasGesture()) openBrowser(url);
                else showStatus("Переход за пределы портала. Если вход не открывается, используй браузер.");
                return true;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                navigationVersion++;
                bookmark.setEnabled(false);
                mainPageFailed = false;
                if (!SdoPortalLinks.trusted(url)) view.stopLoading();
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (!downloadId.isEmpty() && !transferring && !mainPageFailed
                        && SdoPortalLinks.bookmark(startUrl).equals(SdoPortalLinks.bookmark(url))
                        && startUrl.contains("/mod/resource/view.php?")) resolveResource(view);
                bookmark.setEnabled(!mainPageFailed && !SdoPortalLinks.bookmark(url).isEmpty());
                if (batch && isAuthUrl(url)) {
                    if (!pausedForAuth) {
                        pausedForAuth = true;
                        pausedSyncPage = syncPage;
                        syncPage = null;
                    }
                    portal.setVisibility(View.VISIBLE);
                    showStatus("Войди в СДО — синхронизация продолжится автоматически.");
                    return;
                }
                if (batch && pausedForAuth && SdoPortalLinks.portal(url) && !isAuthUrl(url)) {
                    pausedForAuth = false;
                    if (pausedSyncPage != null) {
                        syncQueue.addFirst(pausedSyncPage);
                        pausedSyncPage = null;
                    }
                    advanceSync();
                    return;
                }
                if (automaticSync && !mainPageFailed && SdoPortalLinks.portal(url)) {
                    String path = java.net.URI.create(url).getPath();
                    String requested = SdoPortalLinks.bookmark(startUrl);
                    String currentBookmark = SdoPortalLinks.bookmark(url);
                    boolean validPage = syncPage != null
                        ? syncPage.url().equals(currentBookmark)
                        : !requested.isEmpty()
                        ? requested.equals(currentBookmark)
                        : "/my/".equals(path) || "/my/courses.php".equals(path);
                    if (validPage) {
                        int version = navigationVersion;
                        showStatus(syncPage == null ? "Обновляем каталог по открытой странице СДО…"
                            : "Курсов: " + foundCourses + " · проверено страниц: " + visited
                            + " · файлов: " + foundFiles.size() + " · осталось: " + (syncQueue.size()+1)
                            + " · пропущено: " + (skipped+retryPages.size()));
                        view.postDelayed(() -> importVisibleLinks(true,0,version),700);
                    }
                }
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (!request.isForMainFrame()) return;
                if (batch && syncPage != null) {
                    handleBatchSubpageError(syncPage);
                    return;
                }
                showPortalError();
            }
            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse error) {
                if (!request.isForMainFrame()) return;
                if (batch && syncPage != null) {
                    handleBatchSubpageError(syncPage);
                    return;
                }
                showPortalError();
            }
        });
        portal.setDownloadListener((url, agent, disposition, mime, length) -> {
            if (automaticSync) return;
            if (!SdoPortalLinks.directFile(url)) {
                showStatus("Этот файл доступен через официальный браузер.");
                return;
            }
            if (!downloadId.isEmpty()) { download(url,agent,disposition); return; }
            new AlertDialog.Builder(this).setTitle("Сохранить файл СДО?")
                .setMessage("Орбита получит один документ с портала. После загрузки выбери, куда его сохранить.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Скачать", (dialog, which) -> download(url, agent, disposition))
                .show();
        });
        root.addView(portal, new LinearLayout.LayoutParams(-1, 0, 1));
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(true);
        setContentView(root);
        if (!downloadId.isEmpty()) beginDownload();
        else if (batch && !syncQueue.isEmpty()) advanceSync();
        else if (batch || saved == null || portal.restoreState(saved)==null) {
            String file = SdoPortalLinks.fileLink(startUrl);
            if (file.isEmpty()) portal.loadUrl(startUrl);
            else download(file,settings.getUserAgentString(),null);
        }
    }

    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }

    private Button button(String title, View.OnClickListener action) {
        var button = new Button(this);
        var background = new android.graphics.drawable.GradientDrawable();
        background.setColor(control);
        background.setCornerRadius(dp(14));
        background.setStroke(dp(1), edge);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(palette != null ? palette.withAlpha(accent, 45) : 0x22000000),
            background, null));
        button.setPadding(dp(12),0,dp(12),0);
        button.setMinHeight(dp(44));
        button.setTextColor(foreground);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(action);
        return button;
    }

    private void showMenu(View anchor) {
        var menu = new android.widget.PopupMenu(this,anchor);
        addMenu(menu,"Открыть в браузере",() -> openBrowser(safePortalPage()));
        addMenu(menu,"Обновить страницу",() -> {
            if (downloadId.isEmpty()) portal.reload(); else beginDownload();
        });
        if (bookmark.isEnabled()) addMenu(menu,"Сохранить ссылку",this::saveBookmark);
        if (downloadId.isEmpty()) addMenu(menu,"Импорт ссылок",() -> importVisibleLinks(false,0,navigationVersion));
        addMenu(menu,"Выйти из СДО",this::clearSession);
        menu.show();
    }

    private void addMenu(android.widget.PopupMenu menu,String title,Runnable action) {
        menu.getMenu().add(title).setOnMenuItemClickListener(item -> { action.run(); return true; });
    }

    private void beginDownload() {
        if (transferring) return;
        discardPending();
        retry.setVisibility(View.GONE);
        String file = SdoPortalLinks.fileLink(startUrl);
        if (!file.isEmpty()) {
            portal.setVisibility(View.INVISIBLE);
            download(file,portal.getSettings().getUserAgentString(),null);
        } else {
            portal.setVisibility(View.VISIBLE);
            showStatus("Открываем файл в СДО…");
            retry.setVisibility(View.VISIBLE);
            portal.loadUrl(startUrl);
        }
    }

    private void resolveResource(WebView view) {
        int version = navigationVersion;
        view.evaluateJavascript("""
            (() => {
              if (location.origin !== 'https://online-edu.mirea.ru' || location.pathname !== '/mod/resource/view.php') return '';
              for (const item of document.querySelectorAll('.resourceworkaround a[href], #resourceobject[data], #resourceobject a[href], #resourceobject iframe[src]')) {
                const raw = item.href || item.data || item.src;
                if (raw && new URL(raw).pathname.includes('/mod_resource/content/')) return raw;
              }
              return '';
            })()
            """,value -> {
                if (isFinishing() || isDestroyed() || transferring || version!=navigationVersion) return;
                String link = "";
                try { link=SdoPortalLinks.fileLink(String.valueOf(new org.json.JSONTokener(value).nextValue())); }
                catch (Exception ignored) {}
                if (link.isEmpty()) showStatus("СДО не показало ссылку на файл. Можно повторить или открыть материал через меню.");
                else download(link,view.getSettings().getUserAgentString(),null);
            });
    }
    private static boolean isAuthUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("/login/") || lower.contains("sso.mirea.ru") || lower.contains("login.mirea.ru");
    }

    private void handleBatchSubpageError(SyncPage failed) {
        if (failed == null) return;
        if (retriedUrls.add(failed.url())) {
            syncQueue.addLast(failed);
        } else {
            retryPages.add(failed);
            skipped++;
        }
        syncPage = null;
        mainPageFailed = false;
        advanceSync();
    }

    private void showPortalError() {
        mainPageFailed = true;
        bookmark.setEnabled(false);
        showStatus("СДО не загрузилось. Обнови страницу или открой её в браузере.");
    }
    private String safePortalPage() {
        String current = portal == null ? "" : SdoPortalLinks.bookmark(portal.getUrl());
        return current.isEmpty() ? startUrl : current;
    }
    private void openBrowser(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (RuntimeException error) { if (status != null) showStatus("На телефоне нет браузера для этой ссылки."); }
    }
    private void saveBookmark() {
        String url = SdoPortalLinks.bookmark(portal.getUrl());
        if (url.isEmpty() || mainPageFailed) return;
        String title = portal.getTitle();
        title = title == null ? "" : title.trim();
        if (title.length() > 180) title = title.substring(0,180);
        setResult(RESULT_OK,new Intent().putExtra("sdoUrl",url).putExtra("sdoTitle",title));
        finish();
    }
    private void importVisibleLinks(boolean auto,int attempt,int version) {
        if (isFinishing() || isDestroyed() || version != navigationVersion || auto && !automaticSync) return;
        String page = portal.getUrl();
        if (!SdoPortalLinks.portal(page) || mainPageFailed) return;
        String course = SdoPortalLinks.bookmark(page);
        SyncPage scannedPage=syncPage;
        if(auto && scannedPage!=null && !scannedPage.url().equals(course))return;
        boolean inside = course.contains("/course/view.php?");
        String path = java.net.URI.create(page).getPath();
        boolean attachments = path.equals("/mod/quiz/view.php") || path.equals("/mod/assign/view.php") || path.equals("/mod/folder/view.php") || path.equals("/mod/page/view.php");
        if (!inside && !attachments && !"/my/".equals(path) && !"/my/courses.php".equals(path)) {
            showStatus("Открой «Мои курсы» или конкретный курс СДО для импорта ссылок.");
            return;
        }
        // This reads only links that the official page already displays. There is no page-to-app bridge.
        String script = """
            (() => {
              const inside = location.pathname === '/course/view.php';
              const folder = location.pathname === '/mod/folder/view.php';
              const attachments = ['/mod/quiz/view.php','/mod/assign/view.php','/mod/folder/view.php','/mod/page/view.php'].includes(location.pathname);
              if (location.origin !== 'https://online-edu.mirea.ru' ||
                  (!inside && !attachments && !['/my/','/my/courses.php'].includes(location.pathname))) return '';
              const seen = new Set(), links = [];
              const mainRegion = document.querySelector('#region-main, #page-content, .course-content, [role="main"]');
              const catalog = !inside && !attachments && document.querySelector('[data-region="courses-view"],[data-region="myoverview"],.block_myoverview');
              const scope = attachments ? document : catalog || mainRegion || document;
              for (const anchor of scope.querySelectorAll('a[href]')) {
                if (links.length >= 120) break;
                if (anchor.closest('nav, header, footer, #nav-drawer, .drawer, .navbar, .breadcrumb')) continue;
                const folderTree = folder && anchor.closest('.foldertree, [data-region="foldertree"]');
                const insideCourseContent = inside && anchor.closest('.course-content, .section, [data-region="course-content"]');
                const displayed = folderTree || insideCourseContent
                  || (anchor.getClientRects().length > 0 && getComputedStyle(anchor).visibility !== 'hidden');
                if (!displayed && !attachments) continue;
                let url;
                try { url = new URL(anchor.href); } catch { continue; }
                if (url.origin !== location.origin || url.username || url.password) continue;
                const file = (inside || attachments) && /^[/]pluginfile[.]php[/][0-9]+[/](mod_quiz[/]intro|mod_assign[/](introattachment|intro)|mod_folder[/]content|mod_resource[/]content|mod_page[/]content|course[/]section)[/].+/.test(url.pathname);
                const linkedFolder=attachments && !folder && url.pathname==='/mod/folder/view.php' && anchor.closest('#intro,[data-region="activity-description"]');
                const valid = inside || linkedFolder ? /^\\/mod\\/[a-z][a-z0-9_]{0,38}\\/view\\.php$/.test(url.pathname) : url.pathname === '/course/view.php';
                const ids = url.searchParams.getAll('id');
                if (!displayed && (!file || !anchor.closest('#intro, [data-region="activity-description"], .foldertree, .submissionstatustable'))) continue;
                if (!file && (attachments && !linkedFolder || !valid || ids.length !== 1 || !/^[0-9]{1,15}$/.test(ids[0]))) continue;
                const href = url.origin + url.pathname + (file ? '' : '?id=' + ids[0]);
                let filename='';
                if(file)try{filename=decodeURIComponent(url.pathname.split('/').pop())}catch{}
                const title = (anchor.textContent || anchor.getAttribute('aria-label') || filename || '').replace(/\\s+/g,' ').trim().slice(0,180);
                if (!title || seen.has(href)) continue;
                seen.add(href);
                const section = (anchor.closest('li.section,[data-sectionid]')?.querySelector('h2,h3,h4')?.textContent || '').replace(/\\s+/g,' ').trim().slice(0,100);
                links.push({url:href,title,section});
              }
              const assignment = attachments
                ? document.querySelector('#intro, [data-region="activity-description"]') : null;
              const description = assignment?.innerText?.trim();
              if (description) links.push({description:description.slice(0,1000)});
              if (attachments) {
                const status=document.querySelector('.submissionstatustable .submissionstatussubmitted,.submissionstatustable .submissionstatusdraft');
                if(status)links.push({submission:status.classList.contains('submissionstatussubmitted')?'submitted':'draft'});
                const dates={};
                for(const node of document.querySelectorAll('[data-region="activity-dates"] time[datetime], .activity-dates time[datetime], [data-region="activity-dates"] [data-timestamp]')){
                  const label=node.parentElement.textContent.toLowerCase();
                  const key=/срок сдачи|due:/.test(label)?'dueAt':/закры|заканчива|closes:/.test(label)?'closesAt':/откры|начало|opens:|opened:/.test(label)?'opensAt':'';
                  const raw=node.getAttribute('datetime')||'';
                  const ms=raw&&/(Z|[+-][0-9]{2}:[0-9]{2})$/i.test(raw)?Date.parse(raw):
                    /^[0-9]{10}$/.test(node.dataset.timestamp||'')?Number(node.dataset.timestamp)*1000:NaN;
                  if(key&&Number.isFinite(ms))dates[key]=new Date(ms).toISOString();
                }
                if(Object.keys(dates).length)links.push({dates});
              }
              if (attachments && typeof MutationObserver==='function') {
                const root=document.body;
                if(root && window.__orbitaAttachmentRoot!==root){
                  window.__orbitaAttachmentObserver?.disconnect();
                  window.__orbitaAttachmentRoot=root;
                  window.__orbitaAttachmentChanged=performance.now();
                  window.__orbitaAttachmentObserver=new MutationObserver(records=>{
                    if(records.some(record=>record.type==='attributes'||[...record.addedNodes,...record.removedNodes].some(node=>
                      node.nodeType===1&&(node.matches('a[href], #intro, .foldertree')||node.querySelector('a[href], #intro, .foldertree')))))
                      window.__orbitaAttachmentChanged=performance.now();
                  });
                  window.__orbitaAttachmentObserver.observe(root,{childList:true,subtree:true,attributes:true,attributeFilter:['href']});
                }
                if(window.__orbitaAttachmentChanged!==undefined && performance.now()-window.__orbitaAttachmentChanged<900)
                  links.push({settling:true});
              }
              const contentReady = document.readyState === 'complete'
                && !!(folder ? document.querySelector('.foldertree, [data-region="foldertree"], #region-main .box, #region-main')
                  : inside ? document.querySelector('.course-content, #region-main')
                  : document.querySelector('#region-main, [data-region="courses-view"]'));
              if (contentReady) links.push({emptyConfirmed:true});
              return links;
            })()
            """;
        portal.evaluateJavascript(script, raw -> {
            String currentBookmark = SdoPortalLinks.bookmark(portal.getUrl());
            if (isFinishing() || isDestroyed() || version != navigationVersion
                    || (!page.equals(portal.getUrl()) && !course.equals(currentBookmark))
                    || auto && (!automaticSync || syncPage!=scannedPage || pausedForAuth)) return;
            try {
                var rawLinks = new org.json.JSONArray(raw);
                var links = new org.json.JSONArray();
                var seen = new java.util.HashSet<String>();
                String description="";
                org.json.JSONObject dates=null;
                String submission="";
                boolean settling=false, emptyConfirmed=false;
                for (int i=0;i<Math.min(125,rawLinks.length());i++) {
                    var item = rawLinks.optJSONObject(i);
                    if (item==null) continue;
                    if (item.optBoolean("settling")) { settling=true; continue; }
                    if (item.optBoolean("emptyConfirmed")) { emptyConfirmed=true; continue; }
                    if (attachments && item.has("submission")) { submission=item.optString("submission"); continue; }
                    if (attachments && item.has("dates")) { dates=item.optJSONObject("dates"); continue; }
                    if (attachments && item.has("description")) {
                        description=limited(item.optString("description"),1000);
                        continue;
                    }
                    String url=SdoPortalLinks.bookmark(item.optString("url"));
                    String file = inside || attachments ? SdoPortalLinks.fileLink(item.optString("url")) : "";
                    if (!file.isEmpty()) url=file;
                    String title=limited(item.optString("title"),180);
                    if (url.isEmpty()||title.isEmpty()||(file.isEmpty()&&(attachments&&!url.contains("/mod/folder/view.php?")||!attachments&&inside==url.contains("/course/view.php?")))||!seen.add(url)) continue;
                    links.put(new org.json.JSONObject().put("url",url).put("title",title).put("section",limited(item.optString("section"),100)));
                }
                if (auto) {
                    if(version!=snapshotVersion) observedFiles.clear();
                    if(attachments){
                        for(int i=0;i<links.length();i++){
                            var item=links.getJSONObject(i);
                            if(observedFiles.size()<120)observedFiles.putIfAbsent(item.getString("url"),item);
                        }
                        links=new org.json.JSONArray(new java.util.ArrayList<>(observedFiles.values()));
                    }
                    String snapshot=links.toString();
                    boolean stable=version==snapshotVersion && snapshot.equals(previousSnapshot);
                    stableReads=stable?stableReads+1:0;
                    snapshotVersion=version;
                    previousSnapshot=snapshot;
                    boolean settledEmpty = emptyConfirmed && !settling && attempt >= 2 && links.length() == 0;
                    if (!settledEmpty && attempt<8 && (links.length()==0 || stableReads<2 || settling || (attachments && attempt<2))) {
                        portal.postDelayed(() -> importVisibleLinks(true,attempt+1,version),650);
                        return;
                    }
                    if (batch && syncPage!=null && links.length()==0 && ((description.isEmpty() && dates==null && !emptyConfirmed) || settling)) {
                        retryPages.add(syncPage);
                    }
                }
                if (links.length()==0 && description.isEmpty() && dates==null && !(auto && syncPage != null)) {
                    showStatus("На странице пока нет видимых ссылок. Проверь вход и фильтры СДО.");
                    if (auto && batch && syncPage == null && emptyConfirmed) advanceSync();
                    return;
                }
                var payload = new org.json.JSONObject().put("course",inside?course:"").put("title",limited(portal.getTitle(),180)).put("links",links);
                if (attachments) payload.put("parent",course);
                if (attachments && links.length()==0 && emptyConfirmed) payload.put("empty",true);
                if(!submission.isEmpty())payload.put("submission",submission);
                if(dates!=null)payload.put("dates",dates);
                if (!description.isEmpty()) payload.put("description",description);
                if (auto && batch) {
                    if (syncPage == null && !inside) {
                        if (!appendSyncResult(payload)) return;
                        for (int i=0;i<links.length();i++) {
                            String url=links.getJSONObject(i).getString("url");
                            enqueueSync(url,url,false);
                        }
                    } else if (attachments) {
                        payload.put("course",syncPage != null ? syncPage.course() : course).put("parent",syncPage != null ? syncPage.url() : course);
                        if (!appendSyncResult(payload)) return;
                        for(int i=0;i<links.length();i++){
                            String url=links.getJSONObject(i).getString("url");
                            if(url.contains("/mod/folder/view.php?"))enqueueSync(url,payload.optString("course"),true);
                        }
                    } else {
                        if (!appendSyncResult(payload)) return;
                        String parentCourse = syncPage != null ? syncPage.course() : course;
                        for (int i=links.length()-1;i>=0;i--) {
                            String url=links.getJSONObject(i).getString("url");
                            if (url.contains("/mod/quiz/view.php?") || url.contains("/mod/assign/view.php?") || url.contains("/mod/folder/view.php?") || url.contains("/mod/page/view.php?")) {
                                enqueueSync(url,parentCourse,true);
                            }
                        }
                    }
                    advanceSync();
                    return;
                }
                if (auto) {
                    automaticSync=false;
                    setResult(RESULT_OK,new Intent().putExtra("sdoImport",payload.toString()));
                    finish();
                    return;
                }
                new AlertDialog.Builder(this).setTitle("Импортировать ссылки в Орбиту?")
                    .setMessage("Найдено видимых ссылок: " + links.length() + ".")
                    .setNegativeButton("Отмена",null).setPositiveButton("Импортировать",(dialog,which)->{
                        setResult(RESULT_OK,new Intent().putExtra("sdoImport",payload.toString()));
                        finish();
                    }).show();
            } catch (Exception error) {
                showStatus("Не удалось прочитать ссылки открытой страницы.");
                if (auto && syncPage != null) { retryPages.add(syncPage); advanceSync(); }
            }
        });
    }
    private boolean appendSyncResult(org.json.JSONObject payload) {
        int size = payload.toString().length();
        if (resultSize + size > MAX_SYNC_RESULT) { finishSync(); return false; }
        int count=payload.optJSONArray("links").length();
        if (payload.optString("course").isEmpty()) foundCourses+=count;
        var links=payload.optJSONArray("links");
        for(int i=0;i<links.length();i++){
            String url=links.optJSONObject(i).optString("url");
            if(SdoPortalLinks.directFile(url))foundFiles.add(url);
        }
        syncResults.put(payload);
        resultSize += size;
        return true;
    }

    private void enqueueSync(String url,String course,boolean priority) {
        if (!queued.add(url)) return;
        SyncPage page=new SyncPage(url,course);
        if (queued.size() > MAX_SYNC_PAGES) { retryPages.add(page); return; }
        if(priority)syncQueue.addFirst(page);else syncQueue.addLast(page);
    }

    private void advanceSync() {
        if (!automaticSync || isFinishing()) return;
        if (syncPage != null) visited++;
        syncPage = syncQueue.pollFirst();
        if (syncPage == null) { finishSync(); return; }
        SyncPage next = syncPage;
        // Use the signed-in WebView sequentially. No downloads are started by the scan.
        portal.postDelayed(() -> {
            if (!automaticSync || isFinishing() || syncPage != next) return;
            portal.loadUrl(next.url());
            portal.postDelayed(() -> {
                if (!automaticSync || isFinishing() || syncPage != next || pausedForAuth) return;
                if (!SdoPortalLinks.portal(portal.getUrl()) || isAuthUrl(portal.getUrl())) {
                    pausedForAuth = true;
                    pausedSyncPage = next;
                    portal.setVisibility(View.VISIBLE);
                    showStatus("Войди в СДО — синхронизация продолжится автоматически.");
                    return;
                }
                retryPages.add(next);
                advanceSync();
            },22000);
        },450);
    }

    private void finishSync() {
        if (!automaticSync || isFinishing()) return;
        automaticSync=false;
        try {
            var remaining=new java.util.LinkedHashSet<SyncPage>();
            if (syncPage!=null) remaining.add(syncPage);
            if (pausedSyncPage!=null) remaining.add(pausedSyncPage);
            remaining.addAll(syncQueue);
            remaining.addAll(retryPages);
            var resume=new org.json.JSONArray();
            for(SyncPage page:remaining) {
                if (resume.length()>=500) break;
                resume.put(new org.json.JSONObject().put("url",page.url()).put("course",page.course()));
            }
            String payload = new org.json.JSONObject().put("pages",syncResults).put("resume",resume)
                .put("interruptedByLogin",pausedForAuth).put("files",foundFiles.size()).put("skipped",skipped+remaining.size()).toString();
            if(payload.length()<=200000) setResult(RESULT_OK,new Intent().putExtra("sdoImport",payload));
            else {
                File result=File.createTempFile("sdo-scan-",".json",getCacheDir());
                try(var writer=new java.io.OutputStreamWriter(new java.io.FileOutputStream(result),java.nio.charset.StandardCharsets.UTF_8)){
                    writer.write(payload);
                }
                setResult(RESULT_OK,new Intent().putExtra("sdoScanFile",result.getName()));
            }
        } catch (org.json.JSONException | java.io.IOException error) {
            setResult(RESULT_OK,new Intent().putExtra("sdoScanFailed",true));
        }
        finish();
    }

    private void restoreSyncQueue(String json) {
        if (json==null || json.length()>500000) return;
        try {
            var pages=new org.json.JSONArray(json);
            for(int i=0;i<Math.min(500,pages.length());i++){
                var entry=pages.optJSONObject(i);
                if(entry==null)continue;
                String url=SdoPortalLinks.bookmark(entry.optString("url"));
                String course=SdoPortalLinks.bookmark(entry.optString("course"));
                if(!course.contains("/course/view.php?"))continue;
                if(url.equals(course)||url.contains("/mod/quiz/view.php?")||url.contains("/mod/assign/view.php?")||url.contains("/mod/folder/view.php?")
                    ||url.contains("/mod/page/view.php?"))enqueueSync(url,course,false);
            }
        } catch (org.json.JSONException ignored) {}
    }

    private static String limited(String value,int limit) {
        if (value==null) return "";
        value=value.trim();
        return value.substring(0,Math.min(value.length(),limit));
    }

    private void clearSession() {
        new AlertDialog.Builder(this).setTitle("Выйти из СДО в Орбите?")
            .setMessage("Локальные материалы сохранятся. Сессия системного браузера управляется отдельно.")
            .setNegativeButton("Отмена",null).setPositiveButton("Выйти",(dialog,which)->{
                portal.stopLoading();
                CookieManager.getInstance().removeAllCookies(success -> {
                    CookieManager.getInstance().flush();
                    android.webkit.WebStorage.getInstance().deleteAllData();
                    portal.clearCache(true);
                    portal.clearHistory();
                    portal.loadUrl(startUrl);
                    showStatus("Сессия встроенного СДО очищена.");
                });
            }).show();
    }
    private void showStatus(String text) { status.setText(text); status.setVisibility(View.VISIBLE); }
    private void goBack() {
        if (automaticSync && (syncPage != null || pausedForAuth)) { finishSync(); return; }
        if (portal != null && portal.canGoBack()) portal.goBack();
        else finish();
    }
    @Override public void onBackPressed() { goBack(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (portal != null) portal.saveState(out);
        if (pendingFile != null) out.putString("sdoPortalTemp",pendingFile.getName());
    }

    private void download(String url,String agent,String disposition) {
        if (transferring || pendingFile != null) return;
        transferring=true;
        cancelled=false;
        cancel.setVisibility(View.VISIBLE);
        progress.setVisibility(View.VISIBLE);
        retry.setVisibility(View.GONE);
        if (!downloadId.isEmpty()) portal.setVisibility(View.INVISIBLE);
        showStatus("Скачиваем файл из СДО…");
        DOWNLOADS.execute(()->{
            SdoPortalDownload.Document result=null;
            try {
                result=SdoPortalDownload.fetch(url,agent,disposition,stagingFolder(),()->cancelled);
            } catch (Exception ignored) {}
            final SdoPortalDownload.Document document=result;
            runOnUiThread(()->{
                transferring=false;
                cancel.setVisibility(View.GONE);
                progress.setVisibility(View.GONE);
                if (!downloadId.isEmpty()) retry.setVisibility(View.VISIBLE);
                if (isFinishing() || isDestroyed() || cancelled) {
                    if (document!=null) document.file().delete();
                    if (!isDestroyed()) showStatus("Загрузка отменена.");
                    return;
                }
                if (document==null) { showStatus("Файл не скачался. Повтори загрузку или проверь вход в СДО."); return; }
                pendingFile=document.file();
                if (!downloadId.isEmpty()) { sendToLibrary(document); return; }
                new AlertDialog.Builder(this).setTitle("Документ скачан")
                    .setMessage("Сохрани его в библиотеку Орбиты или выбери папку на устройстве.")
                    .setNegativeButton("Отмена",(dialog,which)->discardPending())
                    .setNeutralButton("Экспорт файла",(dialog,which)->saveOutside(document))
                    .setPositiveButton("В библиотеку",(dialog,which)->sendToLibrary(document))
                    .setOnCancelListener(dialog->discardPending()).show();
            });
        });
    }
    private File stagingFolder() {
        var directory=new File(getCacheDir(),"sdo-portal-downloads");
        if (!directory.isDirectory()) directory.mkdirs();
        return directory;
    }
    private void discardPending() {
        if (pendingFile!=null) pendingFile.delete();
        pendingFile=null;
    }
    private void saveOutside(SdoPortalDownload.Document document) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(document.mime())
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,document.name()),SAVE_FILE);
        } catch(RuntimeException error) { discardPending(); showStatus("Не удалось открыть сохранение файла."); }
    }
    private void sendToLibrary(SdoPortalDownload.Document document) {
        try {
            Uri source=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".materials",document.file(),document.name());
            setResult(RESULT_OK,new Intent().putExtra("sdoDocument",source.toString()).putExtra("sdoDownloadId",downloadId));
            pendingFile=null;
            finish();
        } catch(RuntimeException error) { discardPending(); showStatus("Не удалось передать документ в библиотеку."); }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=SAVE_FILE) return;
        File source=pendingFile;
        pendingFile=null;
        Uri destination=data==null?null:data.getData();
        if (source==null) return;
        if (result!=RESULT_OK || destination==null || !"content".equals(destination.getScheme())) { source.delete(); return; }
        DOWNLOADS.execute(()->{
            boolean saved=false;
            try (var input=new java.io.FileInputStream(source);var output=getContentResolver().openOutputStream(destination,"wt")){
                if (output!=null) { SdoPortalDownload.copy(input,output,()->false); saved=true; }
            } catch (Exception ignored) {}
            finally { source.delete(); }
            final boolean success=saved;
            runOnUiThread(()->{
                if (!isFinishing()&&!isDestroyed()) showStatus(success?"Документ сохранён. Добавить его в библиотеку можно через «Импорт файлов».":"Не удалось записать документ.");
            });
        });
    }
    @Override protected void onDestroy() {
        cancelled=true;
        if (isFinishing()&&pendingFile!=null) pendingFile.delete();
        if (portal!=null) { portal.stopLoading(); portal.destroy(); }
        super.onDestroy();
    }
}
