package com.mohamed.radio;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    // ثيمات: {خلفية، بطاقة، لون مميز، نص، نص باهت}
    private static final String[][] THEMES = {
            {"دافئ", "#171310", "#26201B", "#F59E0B", "#FFF7ED", "#C9BBA9"},
            {"أخضر", "#0B1712", "#16241C", "#34D399", "#ECFDF5", "#A7C4B5"},
            {"أزرق ليلي", "#0B1220", "#16213A", "#60A5FA", "#EFF6FF", "#A9BEDD"},
            {"بنفسجي", "#160F24", "#241839", "#C084FC", "#FAF5FF", "#C4B0DD"},
    };
    private int BG, CARD, ACCENT, TEXT, MUTED;
    private float fontScale = 1f;

    private SharedPreferences prefs;
    private Set<String> favorites;
    private List<Stations.Station> shown = new ArrayList<Stations.Station>();
    private StationAdapter adapter;
    private EditText search;
    private Button favFilterBtn;
    private boolean favOnly = false;
    private String category = "الكل";
    private LinearLayout tabsRow, recentsRow;
    private HorizontalScrollView recentsScroll;
    private TextView nowName, nowStatus, nowTitleView, emptyText;
    private Button playBtn;
    private ProgressBar progress;
    private TextView lastUpdateText;
    private volatile boolean updateCancelled = false;
    private volatile boolean updating = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = StationStore.prefs(this);
        // دفاعي (2.5): الترحيل/المفضلة/الثيم لا تنهار بدء التشغيل أبدًا
        try { StationStore.migrate24(this); } catch (Throwable ignored) {}
        try { favorites = StationStore.favorites(this); }
        catch (Throwable t) { favorites = new HashSet<String>(); }
        if (favorites == null) favorites = new HashSet<String>();
        try { applyThemeVars(); } catch (Throwable t) {
            BG = Color.parseColor(THEMES[0][1]); CARD = Color.parseColor(THEMES[0][2]);
            ACCENT = Color.parseColor(THEMES[0][3]); TEXT = Color.parseColor(THEMES[0][4]);
            MUTED = Color.parseColor(THEMES[0][5]);
        }
        try { fontScale = prefs.getBoolean("big_font", false) ? 1.3f : 1f; }
        catch (Throwable t) { fontScale = 1f; }

        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        try { buildUi(); } catch (Throwable t) {
            // ملاذ أخير: شاشة بسيطة بدل الانهيار المتكرر، مع رمز الخطأ للتشخيص
            TextView fallback = new TextView(this);
            fallback.setText("راديو مصر\nحدث خطأ في تحميل الواجهة، أعد فتح التطبيق."
                    + "\nرمز الخطأ: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " — " + t.getMessage()));
            fallback.setTextSize(18);
            fallback.setPadding(dp(24), dp(48), dp(24), dp(24));
            setContentView(fallback);
            return;
        }
        RadioService.setListener(new RadioService.Listener() {
            @Override public void onStateChanged() {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        updateNowPlaying();
                        if (adapter != null) adapter.notifyDataSetChanged();
                        refreshRecents();
                    }
                });
            }
        });
        try { refreshList(); } catch (Throwable ignored) {}
        try { updateNowPlaying(); } catch (Throwable ignored) {}
    }

    private void applyThemeVars() {
        int t; try { t = prefs.getInt("theme", 0); } catch (Throwable e) { t = 0; }
        if (t < 0 || t >= THEMES.length) t = 0;
        BG = Color.parseColor(THEMES[t][1]);
        CARD = Color.parseColor(THEMES[t][2]);
        ACCENT = Color.parseColor(THEMES[t][3]);
        TEXT = Color.parseColor(THEMES[t][4]);
        MUTED = Color.parseColor(THEMES[t][5]);
    }

    private float fs(float size) { return size * fontScale; }

    /**
     * إصلاح تداخل المحتوى مع شريطي الحالة والتنقل (2.3).
     * targetSdk 35 يفعّل edge-to-edge على أندرويد 15، فيبدأ المحتوى تحت
     * شريط الحالة وتختفي أيقونات الأعلى خلف الساعة/البطارية.
     * الحل: المحتوى يرسم خلف الشريطين (خلفية الثيم تملأ الشاشة) لكن حشوة
     * الجذر تزيد بمقدار insets النظام بالضبط + مسافة تنفس صغيرة، فيبدأ
     * الهيدر أسفل شريط الحالة وينتهي المشغّل فوق شريط التنقل/الإيماءات.
     * على أجهزة لا ترسل insets (المحتوى مضبوط أصلًا) تبقى الحشوة الأساسية
     * فقط، فلا مسافة مزدوجة. الحوارات (اكتشف/منبه/إعدادات) AlertDialog
     * يديرها النظام ولا تعاني التداخل.
     */
    private void applySystemBarInsets(final View root) {
        // سبب انهيار 2.3-2.5 المؤكد (أُعيد إنتاجه بـ Robolectric على SDK 35):
        // window.getInsetsController() كان يُستدعى قبل setContentView،
        // فالـ decor لم يُنشأ بعد (mDecor == null) ويرمي PhoneWindow
        // NullPointerException على كل جهاز أندرويد 11+. الإصلاح: إنشاء
        // الـ decor صراحة بـ getDecorView() أولًا وأخذ المتحكم منه.
        // وحماية إضافية: أي خطأ هنا لا يمنع فتح الواجهة أبدًا.
        try { applySystemBarInsetsInternal(root); } catch (Throwable ignored) {}
    }

    private void applySystemBarInsetsInternal(final View root) {
        Window window = getWindow();
        View decor = window.getDecorView(); // ينشئ الـ decor إن لم يوجد
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                // خلفيات الثيمات الأربعة داكنة: أيقونات شريط حالة فاتحة
                controller.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } else {
            // أندرويد 8-10: النظام يضع المحتوى أسفل شريط الحالة أصلًا
            // (لا edge-to-edge)، فالحشوة الأساسية تكفي ولا نضيف insets
            // حتى لا تتضاعف المسافة. نكتفي بأيقونات فاتحة على الداكن.
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            return;
        }
        final int baseSide = dp(12), baseTop = dp(8), baseBottom = dp(8);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                try { return applyInsets(v, insets, baseSide, baseTop, baseBottom); }
                catch (Throwable t) { return insets; }
            }
            private WindowInsets applyInsets(View v, WindowInsets insets,
                                             int baseSide, int baseTop, int baseBottom) {
                int top, bottom, left, right;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.statusBars()
                                    | WindowInsets.Type.navigationBars()
                                    | WindowInsets.Type.displayCutout());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    top = bars.top;
                    // لوحة المفاتيح لا تغطي المشغّل: الحشوة السفلية بالأكبر منهما
                    bottom = Math.max(bars.bottom, ime.bottom);
                    left = bars.left;
                    right = bars.right;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                    left = insets.getSystemWindowInsetLeft();
                    right = insets.getSystemWindowInsetRight();
                }
                v.setPadding(baseSide + left, baseTop + top,
                        baseSide + right, baseBottom + bottom);
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    private void buildUi() {
        // تخطيط مدمج (2.2): قائمة المحطات هي العنصر الأساسي وتأخذ أغلب الشاشة،
        // الهيدر مضغوط في صفوف صغيرة، والمشغّل شريط سفلي صغير لا يغطي القائمة.
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        applySystemBarInsets(root);

        // صف العنوان + أيقونات اكتشف/منبه/إعدادات
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("📻 راديو مصر");
        title.setTextSize(fs(20));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        title.setSingleLine(true);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button discoverBtn = iconButton("🔍", "اكتشف محطات");
        discoverBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDiscoverDialog(); }
        });
        header.addView(discoverBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        Button alarmBtn = iconButton("⏰", "منبّه الراديو");
        alarmBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAlarmDialog(); }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(44), dp(44));
        alp.setMarginStart(dp(6));
        header.addView(alarmBtn, alp);
        Button settingsBtn = iconButton("⚙", "الإعدادات: الثيمات وحجم الخط");
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSettingsDialog(); }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(44), dp(44));
        slp.setMarginStart(dp(6));
        header.addView(settingsBtn, slp);
        root.addView(header);

        // زر التحديث التلقائي مدمج + سطر تاريخ آخر تحديث صغير
        Button updateBtn = bigButton("🔄 تحديث المحطات تلقائيًا");
        LinearLayout.LayoutParams ubp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        ubp.topMargin = dp(6);
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAutoUpdate(); }
        });
        root.addView(updateBtn, ubp);

        lastUpdateText = new TextView(this);
        lastUpdateText.setTextSize(fs(11));
        lastUpdateText.setTextColor(MUTED);
        lastUpdateText.setSingleLine(true);
        lastUpdateText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lastUpdateText.setPadding(0, dp(3), 0, 0);
        root.addView(lastUpdateText);
        refreshLastUpdate();

        // البحث + المفضلة
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.topMargin = dp(6);
        search = new EditText(this);
        search.setHint("ابحث عن محطة…");
        search.setTextSize(fs(15));
        search.setTextColor(TEXT);
        search.setHintTextColor(MUTED);
        search.setSingleLine(true);
        search.setBackground(rounded(CARD, dp(12)));
        search.setPadding(dp(12), dp(8), dp(12), dp(8));
        search.setMinHeight(dp(44));
        searchRow.addView(search, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        favFilterBtn = chipButton("★ المفضلة");
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        fp.setMarginStart(dp(8));
        searchRow.addView(favFilterBtn, fp);
        root.addView(searchRow, srp);

        // تبويبات التصنيفات مدمجة
        HorizontalScrollView tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setPadding(0, dp(6), 0, dp(2));
        tabsScroll.addView(tabsRow);
        root.addView(tabsScroll);
        buildTabs();

        // آخر محطات: صف أفقي صغير واحد (العنوان داخل الصف)
        recentsScroll = new HorizontalScrollView(this);
        recentsScroll.setHorizontalScrollBarEnabled(false);
        recentsRow = new LinearLayout(this);
        recentsRow.setOrientation(LinearLayout.HORIZONTAL);
        recentsRow.setGravity(Gravity.CENTER_VERTICAL);
        recentsRow.setPadding(0, dp(4), 0, dp(2));
        recentsScroll.addView(recentsRow);
        root.addView(recentsScroll);
        refreshRecents();

        // رسالة فراغ القائمة (تبويب/مفضلة/بحث بلا نتائج) — تُنشأ فعليًا هنا
        emptyText = new TextView(this);
        emptyText.setTextSize(fs(15));
        emptyText.setTextColor(MUTED);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPadding(dp(16), dp(24), dp(16), dp(24));
        emptyText.setVisibility(View.GONE);
        root.addView(emptyText);

        // قائمة المحطات: تأخذ كل المساحة الباقية وقابلة للتمرير،
        // وتنتهي فوق شريط المشغّل فلا يغطيها شيء وآخر محطة قابلة للضغط.
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(dp(6));
        list.setPadding(0, dp(6), 0, dp(6));
        list.setClipToPadding(false);
        adapter = new StationAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // شريط مشغّل سفلي مدمج (mini player)
        LinearLayout now = new LinearLayout(this);
        now.setOrientation(LinearLayout.HORIZONTAL);
        now.setGravity(Gravity.CENTER_VERTICAL);
        now.setBackground(rounded(CARD, dp(14)));
        now.setPadding(dp(10), dp(6), dp(6), dp(6));

        LinearLayout nowTexts = new LinearLayout(this);
        nowTexts.setOrientation(LinearLayout.VERTICAL);
        nowName = new TextView(this);
        nowName.setTextSize(fs(16));
        nowName.setTypeface(Typeface.DEFAULT_BOLD);
        nowName.setTextColor(TEXT);
        nowName.setSingleLine(true);
        nowName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowTexts.addView(nowName);

        nowTitleView = new TextView(this);
        nowTitleView.setTextSize(fs(12));
        nowTitleView.setTextColor(TEXT);
        nowTitleView.setSingleLine(true);
        nowTitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowTitleView.setVisibility(View.GONE);
        nowTexts.addView(nowTitleView);

        nowStatus = new TextView(this);
        nowStatus.setTextSize(fs(12));
        nowStatus.setTextColor(ACCENT);
        nowStatus.setSingleLine(true);
        nowStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowTexts.addView(nowStatus);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        nowTexts.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));

        nowTexts.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPlayerMenu(); }
        });
        now.addView(nowTexts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button prevBtn = iconButton("⏮", "المحطة السابقة");
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendService(RadioService.ACTION_PREV, null, 0); }
        });
        LinearLayout.LayoutParams pvlp = new LinearLayout.LayoutParams(dp(44), dp(48));
        pvlp.setMarginStart(dp(4));
        now.addView(prevBtn, pvlp);

        playBtn = new Button(this);
        playBtn.setText("▶");
        playBtn.setTextSize(22);
        playBtn.setTypeface(Typeface.DEFAULT_BOLD);
        playBtn.setTextColor(Color.BLACK);
        playBtn.setBackground(rounded(ACCENT, dp(14)));
        playBtn.setPadding(0, 0, 0, 0);
        playBtn.setMinWidth(0);
        playBtn.setMinimumWidth(0);
        playBtn.setContentDescription("تشغيل");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(56), dp(48));
        plp.setMarginStart(dp(4));
        now.addView(playBtn, plp);

        Button nextBtn = iconButton("⏭", "المحطة التالية");
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendService(RadioService.ACTION_NEXT, null, 0); }
        });
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(44), dp(48));
        nlp.setMarginStart(dp(4));
        now.addView(nextBtn, nlp);

        Button menuBtn = iconButton("⋮", "خيارات: إيقاف، مؤقت النوم، مشاركة");
        menuBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPlayerMenu(); }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(40), dp(48));
        mlp.setMarginStart(dp(2));
        now.addView(menuBtn, mlp);
        root.addView(now);

        setContentView(root);

        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { refreshList(); }
            public void afterTextChanged(Editable s) {}
        });
        favFilterBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                favOnly = !favOnly; // المفضلة فقط، دون خلط مع فلتر التبويب
                updateFavButton();
                refreshList();
            }
        });
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Stations.Station cur = RadioService.getCurrent();
                if (cur == null || RadioService.getState() == RadioService.State.IDLE) {
                    Stations.Station last = StationStore.lastStation(MainActivity.this);
                    if (last != null) playStation(last);
                    else if (!shown.isEmpty()) playStation(shown.get(0));
                } else if (RadioService.getState() == RadioService.State.ERROR) {
                    playStation(cur);
                } else {
                    sendService(RadioService.ACTION_TOGGLE, null, 0);
                }
            }
        });
    }

    /** قائمة المشغّل: إيقاف / مؤقت النوم / مشاركة (بدل أزرار كبيرة دائمة). */
    private void showPlayerMenu() {
        String sleepLabel = RadioService.getSleepMinutes() > 0
                ? "🌙 مؤقت النوم (يتوقف بعد " + RadioService.getSleepMinutes() + " دقيقة)"
                : "🌙 مؤقت النوم";
        new AlertDialog.Builder(this)
                .setTitle(nowName.getText().toString())
                .setItems(new String[]{"⏹ إيقاف", sleepLabel, "↗ مشاركة المحطة"},
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                if (which == 0)
                                    sendService(RadioService.ACTION_STOP, null, 0);
                                else if (which == 1) showSleepDialog();
                                else shareCurrent();
                            }
                        })
                .show();
    }

    private void updateFavButton() {
        if (favFilterBtn == null) return;
        favFilterBtn.setText(favOnly ? "★ المفضلة فقط" : "★ المفضلة");
        favFilterBtn.setTextColor(favOnly ? Color.BLACK : TEXT);
        favFilterBtn.setBackground(rounded(favOnly ? ACCENT : CARD, dp(12)));
    }

    /** تبويبات بعدد محطات كل تصنيف، مثل «أغاني (12)». */
    private void buildTabs() {
        if (tabsRow == null) return;
        try { buildTabsInternal(); } catch (Throwable ignored) {}
    }
    private void buildTabsInternal() {
        java.util.Map<String, Integer> counts =
                UpdateLogic.categoryCounts(StationStore.all(this));
        tabsRow.removeAllViews();
        for (final String cat : Stations.CATEGORIES) {
            Integer n = counts.get(cat);
            Button b = chipButton(cat + " (" + (n == null ? 0 : n) + ")");
            b.setTextSize(fs(13));
            b.setPadding(dp(10), dp(4), dp(10), dp(4));
            boolean selected = !favOnly && cat.equals(category);
            b.setTextColor(selected ? Color.BLACK : TEXT);
            b.setBackground(rounded(selected ? ACCENT : CARD, dp(20)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
            lp.setMarginEnd(dp(8));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    category = cat;
                    favOnly = false; // العودة لفلتر التبويب وحده
                    updateFavButton();
                    refreshList();
                }
            });
            tabsRow.addView(b, lp);
        }
    }

    private void refreshRecents() {
        if (recentsRow == null) return;
        try { refreshRecentsInternal(); } catch (Throwable ignored) {}
    }
    private void refreshRecentsInternal() {
        recentsRow.removeAllViews();
        List<String> ids = StationStore.recentIds(this);
        int count = 0;
        for (String id : ids) {
            final Stations.Station s = StationStore.find(this, id);
            if (s == null) continue;
            if (count == 0) {
                TextView label = new TextView(this);
                label.setText("🕘 آخرها:");
                label.setTextSize(fs(12));
                label.setTextColor(MUTED);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                llp.setMarginEnd(dp(6));
                recentsRow.addView(label, llp);
            }
            Button chip = chipButton("▶ " + s.name);
            chip.setTextSize(fs(13));
            chip.setBackground(rounded(CARD, dp(18)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            lp.setMarginEnd(dp(6));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { playStation(s); }
            });
            recentsRow.addView(chip, lp);
            count++;
        }
        if (recentsScroll != null)
            recentsScroll.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }

    @Override protected void onDestroy() {
        RadioService.setListener(null);
        super.onDestroy();
    }

    private void showSettingsDialog() {
        String[] labels = new String[THEMES.length + 1];
        for (int i = 0; i < THEMES.length; i++) labels[i] = "ثيم: " + THEMES[i][0];
        labels[THEMES.length] = StationStore.safeGetBoolean(this, "big_font", false)
                ? "حجم الخط: كبير (اضغط للعادي)" : "حجم الخط: عادي (اضغط للكبير)";
        new AlertDialog.Builder(this)
                .setTitle("الإعدادات")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which < THEMES.length) {
                            prefs.edit().putInt("theme", which).apply();
                        } else {
                            prefs.edit().putBoolean("big_font",
                                    !StationStore.safeGetBoolean(MainActivity.this, "big_font", false)).apply();
                        }
                        recreate();
                    }
                }).show();
    }

    private void showSleepDialog() {
        final String[] labels = {"إيقاف المؤقت", "15 دقيقة", "30 دقيقة", "60 دقيقة", "90 دقيقة"};
        final int[] values = {0, 15, 30, 60, 90};
        new AlertDialog.Builder(this)
                .setTitle("مؤقت النوم (يقل الصوت تدريجيًا قبل الإيقاف)")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        sendService(RadioService.ACTION_SLEEP, null, values[which]);
                        updateNowPlaying();
                    }
                }).show();
    }

    private void shareCurrent() {
        Stations.Station cur = RadioService.getCurrent();
        if (cur == null) cur = StationStore.lastStation(this);
        if (cur == null) {
            Toast.makeText(this, "شغّل محطة أولًا ثم شاركها", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, cur.name);
        send.putExtra(Intent.EXTRA_TEXT,
                "🎧 بسمع دلوقتي: " + cur.name + "\nرابط البث المباشر: " + cur.url);
        startActivity(Intent.createChooser(send, "مشاركة المحطة"));
    }

    // ---------- منبّه الراديو ----------
    private void showAlarmDialog() {
        boolean enabled = StationStore.safeGetBoolean(this, "alarm_enabled", false);
        if (enabled) {
            Stations.Station s = StationStore.deserialize(StationStore.safeGetString(this, "alarm_station"));
            String when = String.format("%02d:%02d",
                    StationStore.safeGetInt(this, "alarm_hour", 7), StationStore.safeGetInt(this, "alarm_minute", 0));
            new AlertDialog.Builder(this)
                    .setTitle("⏰ منبّه الراديو")
                    .setMessage("المنبّه شغال يوميًا الساعة " + when
                            + (s != null ? " على محطة: " + s.name : ""))
                    .setPositiveButton("تغيير", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) { pickAlarmStation(); }
                    })
                    .setNegativeButton("إيقاف المنبّه", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            prefs.edit().putBoolean("alarm_enabled", false).apply();
                            AlarmReceiver.cancel(MainActivity.this);
                            Toast.makeText(MainActivity.this, "تم إيقاف المنبّه",
                                    Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNeutralButton("إغلاق", null)
                    .show();
        } else {
            pickAlarmStation();
        }
    }

    private void pickAlarmStation() {
        final List<Stations.Station> all = StationStore.all(this);
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("اختر محطة المنبّه")
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        pickAlarmTime(all.get(which));
                    }
                }).show();
    }

    private void pickAlarmTime(final Stations.Station station) {
        int h = StationStore.safeGetInt(this, "alarm_hour", 7);
        int m = StationStore.safeGetInt(this, "alarm_minute", 0);
        new TimePickerDialog(this, new TimePickerDialog.OnTimeSetListener() {
            @Override public void onTimeSet(TimePicker view, int hour, int minute) {
                prefs.edit()
                        .putBoolean("alarm_enabled", true)
                        .putInt("alarm_hour", hour)
                        .putInt("alarm_minute", minute)
                        .putString("alarm_station", StationStore.serialize(station))
                        .apply();
                AlarmReceiver.schedule(MainActivity.this);
                Toast.makeText(MainActivity.this,
                        String.format("⏰ هيشتغل الراديو يوميًا %02d:%02d على %s",
                                hour, minute, station.name),
                        Toast.LENGTH_LONG).show();
            }
        }, h, m, false).show();
    }

    // ---------- اكتشاف المحطات (Radio Browser) ----------
    private void showDiscoverDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));

        final EditText query = new EditText(this);
        query.setHint("ابحث بالاسم… مثال: Quran أو نجوم");
        query.setSingleLine(true);
        box.addView(query);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button egBtn = smallButton("🇪🇬 مصرية");
        Button arBtn = smallButton("🌍 عربية");
        Button searchBtn = smallButton("🔍 بحث");
        row.addView(egBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.setMarginStart(dp(6));
        row.addView(arBtn, rp);
        LinearLayout.LayoutParams rp2 = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp2.setMarginStart(dp(6));
        row.addView(searchBtn, rp2);
        box.addView(row);

        final TextView status = new TextView(this);
        status.setText("اضغط «مصرية» أو «عربية» للبحث، أو اكتب اسمًا واضغط بحث.\n"
                + "النجمة ★ اختيارية للمفضلة فقط؛ الحفظ لم يعد يحتاجها — "
                + "«تحديث المحطات تلقائيًا» يفحص ويحفظ الشغالة لوحده.");
        status.setPadding(0, dp(8), 0, dp(8));
        box.addView(status);

        Button autoUpdateBtn = smallButton("🔄 تحديث المحطات تلقائيًا (فحص وحفظ الشغالة)");
        autoUpdateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAutoUpdate(); }
        });
        LinearLayout.LayoutParams aubp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aubp.topMargin = dp(8);
        box.addView(autoUpdateBtn, aubp);

        final List<Stations.Station> results = new ArrayList<Stations.Station>();
        final ListView resultsList = new ListView(this);
        final BaseAdapter resultsAdapter = new BaseAdapter() {
            public int getCount() { return results.size(); }
            public Object getItem(int p) { return results.get(p); }
            public long getItemId(int p) { return p; }
            public View getView(int pos, View convert, ViewGroup parent) {
                final Stations.Station s = results.get(pos);
                LinearLayout r = new LinearLayout(MainActivity.this);
                r.setOrientation(LinearLayout.HORIZONTAL);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(8), dp(10), dp(4), dp(10));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                TextView n = new TextView(MainActivity.this);
                n.setText(s.name);
                n.setTextSize(fs(17));
                n.setTypeface(Typeface.DEFAULT_BOLD);
                TextView inf = new TextView(MainActivity.this);
                inf.setText((s.info.isEmpty() ? "" : s.info + " • ") + s.category);
                inf.setTextSize(fs(13));
                texts.addView(n); texts.addView(inf);
                r.addView(texts, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Button star = new Button(MainActivity.this);
                star.setText("★");
                star.setTextSize(22);
                star.setContentDescription("حفظ في القائمة والمفضلة");
                star.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Stations.Station saved = StationStore.saveCustom(MainActivity.this, s);
                        favorites.add(saved.id);
                        StationStore.saveFavoriteSnapshot(MainActivity.this, saved);
                        StationStore.saveFavorites(MainActivity.this, favorites);
                        refreshList();
                        Toast.makeText(MainActivity.this,
                                "اتحفظت «" + saved.name + "» في قائمتك ومفضلتك ★",
                                Toast.LENGTH_SHORT).show();
                    }
                });
                r.addView(star, new LinearLayout.LayoutParams(dp(56), dp(56)));
                r.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { playStation(s); }
                });
                return r;
            }
        };
        resultsList.setAdapter(resultsAdapter);
        box.addView(resultsList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("🔍 اكتشف محطات")
                .setView(box)
                .setNegativeButton("إغلاق", null)
                .create();

        View.OnClickListener fetch = new View.OnClickListener() {
            @Override public void onClick(View v) {
                String url;
                if (v == egBtn) {
                    url = "https://de1.api.radio-browser.info/json/stations/search"
                            + "?countrycode=EG&hidebroken=true&order=clickcount&reverse=true&limit=60";
                } else if (v == arBtn) {
                    url = "https://de1.api.radio-browser.info/json/stations/search"
                            + "?language=arabic&hidebroken=true&order=clickcount&reverse=true&limit=60";
                } else {
                    String q = query.getText().toString().trim();
                    if (q.isEmpty()) {
                        status.setText("اكتب اسم المحطة أولًا ثم اضغط بحث.");
                        return;
                    }
                    try {
                        url = "https://de1.api.radio-browser.info/json/stations/search?name="
                                + URLEncoder.encode(q, "UTF-8")
                                + "&hidebroken=true&order=clickcount&reverse=true&limit=60";
                    } catch (Exception e) { return; }
                }
                status.setText("جارٍ البحث عن محطات…");
                results.clear();
                resultsAdapter.notifyDataSetChanged();
                fetchStations(url, results, resultsAdapter, status);
            }
        };
        egBtn.setOnClickListener(fetch);
        arBtn.setOnClickListener(fetch);
        searchBtn.setOnClickListener(fetch);
        dialog.show();
    }

    // ---------- التحديث التلقائي: بحث + فحص + حفظ الشغالة ----------
    private void refreshLastUpdate() {
        if (lastUpdateText == null) return;
        long t = StationStore.lastAutoUpdate(this);
        if (t <= 0) {
            lastUpdateText.setText("لسه ما عملتش تحديث تلقائي — الزر اللي فوق بيفحص ويحفظ الشغالة لوحده ★ للمفضلة بس");
        } else {
            String when = new SimpleDateFormat("d MMMM، h:mm a",
                    new Locale("ar", "EG")).format(new Date(t));
            lastUpdateText.setText("آخر تحديث تلقائي: " + when + " — ★ للمفضلة بس، الحفظ تلقائي");
        }
    }

    private JSONArray fetchJsonArray(String url) {
        String[] mirrors = {url,
                url.replace("de1.api.radio-browser.info", "nl1.api.radio-browser.info"),
                url.replace("de1.api.radio-browser.info", "at1.api.radio-browser.info")};
        for (String mirror : mirrors) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(mirror).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "RadioMasr/2.6 (Android)");
                if (conn.getResponseCode() != 200) continue;
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                return new JSONArray(sb.toString());
            } catch (Exception e) {
                // جرّب المرآة التالية
            }
        }
        return null;
    }

    private List<UpdateLogic.Candidate> parseCandidates(JSONArray arr) {
        List<UpdateLogic.Candidate> out = new ArrayList<UpdateLogic.Candidate>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("name", "").trim();
            String stream = o.optString("url_resolved", "").trim();
            if (name.isEmpty() || stream.isEmpty()) continue;
            if (!stream.startsWith("https://") && !stream.contains("radiojar.com")) continue;
            if (stream.endsWith(".m3u8")) continue;
            if (o.has("lastcheckok") && o.optInt("lastcheckok", 1) == 0) continue;
            String country = o.optString("country", "");
            String code = o.optString("countrycode", "");
            String tags = o.optString("tags", "");
            int bitrate = o.optInt("bitrate", 0);
            String info = arabicCountry(country)
                    + (bitrate > 0 ? " • " + bitrate + " kbps" : "");
            Stations.Station st = new Stations.Station(
                    "disc_" + Math.abs(stream.hashCode()),
                    name.replaceAll("\\s+", " "), info, stream,
                    UpdateLogic.classify(name, tags), true, false, tags);
            out.add(new UpdateLogic.Candidate(st, "EG".equalsIgnoreCase(code),
                    o.optInt("votes", 0), o.optInt("clickcount", 0)));
        }
        return out;
    }

    private void fetchStations(final String url, final List<Stations.Station> results,
                               final BaseAdapter adapter, final TextView status) {
        new Thread(new Runnable() {
            @Override public void run() {
                JSONArray arr = fetchJsonArray(url);
                final List<Stations.Station> found = new ArrayList<Stations.Station>();
                if (arr != null) {
                    List<Stations.Station> raw = new ArrayList<Stations.Station>();
                    for (UpdateLogic.Candidate c : parseCandidates(arr)) raw.add(c.station);
                    found.addAll(UpdateLogic.dedupe(raw));
                }
                final boolean failed = arr == null;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        results.clear();
                        results.addAll(found);
                        adapter.notifyDataSetChanged();
                        if (failed)
                            status.setText("تعذر البحث الآن. تأكد من الإنترنت وحاول مرة أخرى.");
                        else if (found.isEmpty())
                            status.setText("لم أجد محطات مطابقة. جرّب اسمًا آخر.");
                        else status.setText("لقيت " + found.size()
                                + " محطة. اضغط للتشغيل، و★ للمفضلة فقط. "
                                + "أو اضغط «تحديث المحطات تلقائيًا» فوق لفحص وحفظ الشغالة كلها لوحدها.");
                    }
                });
            }
        }).start();
    }

    /** فحص سريع: اتصال قصير وقراءة عيّنة صوت صغيرة للتأكد أن البث حي. */
    private boolean probeStation(String streamUrl) {
        String current = streamUrl;
        for (int redirect = 0; redirect <= 3; redirect++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(4000);
                conn.setRequestProperty("User-Agent", "Lavf/58.76.100");
                conn.setRequestProperty("Icy-MetaData", "1");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null || loc.isEmpty()) return false;
                    if (loc.startsWith("/")) {
                        URL base = new URL(current);
                        loc = base.getProtocol() + "://" + base.getHost()
                                + (base.getPort() > 0 ? ":" + base.getPort() : "") + loc;
                    }
                    // النص الواضح مسموح لنطاق radiojar فقط (إعداد أمان الشبكة)
                    if (loc.startsWith("http://") && !loc.contains("radiojar.com"))
                        return false;
                    current = loc;
                    continue;
                }
                if (code != 200) return false;
                String type = conn.getContentType();
                boolean audioType = type == null
                        || type.startsWith("audio/")
                        || type.startsWith("application/ogg")
                        || type.startsWith("application/octet-stream")
                        || conn.getHeaderField("icy-name") != null
                        || conn.getHeaderField("icy-metaint") != null;
                if (!audioType) return false;
                InputStream in = conn.getInputStream();
                byte[] buf = new byte[4096];
                int total = 0;
                long deadline = System.currentTimeMillis() + 8000;
                while (total < 16384 && System.currentTimeMillis() < deadline
                        && !updateCancelled) {
                    int n;
                    try {
                        n = in.read(buf, 0, Math.min(buf.length, 16384 - total));
                    } catch (Exception e) {
                        break;
                    }
                    if (n < 0) break;
                    total += n;
                    if (total >= 4096) break;
                }
                try { in.close(); } catch (Exception ignored) {}
                return total >= 2048;
            } catch (Exception e) {
                return false;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return false;
    }

    private void startAutoUpdate() {
        if (updating) {
            Toast.makeText(this, "التحديث شغال دلوقتي، استنى يخلص", Toast.LENGTH_SHORT).show();
            return;
        }
        updating = true;
        updateCancelled = false;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        final TextView status = new TextView(this);
        status.setText("جارٍ البحث عن محطات مصرية وعربية…");
        status.setTextSize(fs(16));
        box.addView(status);
        final ProgressBar bar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(12);
        box.addView(bar, blp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("🔄 تحديث المحطات تلقائيًا")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("إلغاء", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        updateCancelled = true;
                    }
                })
                .create();
        dialog.show();

        final List<Stations.Station> previous = StationStore.all(this);
        final Set<String> favIds = new HashSet<String>(favorites);

        new Thread(new Runnable() {
            @Override public void run() {
                String egUrl = "https://de1.api.radio-browser.info/json/stations/search"
                        + "?countrycode=EG&hidebroken=true&order=clickcount&reverse=true&limit=80";
                String arUrl = "https://de1.api.radio-browser.info/json/stations/search"
                        + "?language=arabic&hidebroken=true&order=clickcount&reverse=true&limit=80";
                JSONArray egArr = updateCancelled ? null : fetchJsonArray(egUrl);
                JSONArray arArr = updateCancelled ? null : fetchJsonArray(arUrl);
                if (updateCancelled) { finishUpdate(dialog, null); return; }
                if (egArr == null && arArr == null) {
                    finishUpdate(dialog,
                            "تعذر الاتصال بخدمة المحطات. تأكد من الإنترنت وحاول مرة أخرى.\n"
                                    + "قائمتك الحالية زي ما هي، ما اتغيرتش.");
                    return;
                }
                List<UpdateLogic.Candidate> candidates = UpdateLogic.selectCandidates(
                        parseCandidates(egArr), parseCandidates(arArr), 40, 60);
                if (candidates.isEmpty()) {
                    finishUpdate(dialog,
                            "ما لقيتش محطات جديدة المرة دي. قائمتك الحالية زي ما هي.");
                    return;
                }
                // قائمة الفحص: المرشحون + مفضلة سابقة ليست بينهم (لتعليمها إن فشلت)
                final List<Stations.Station> probeList = new ArrayList<Stations.Station>();
                Set<String> probeUrls = new HashSet<String>();
                for (UpdateLogic.Candidate c : candidates) {
                    probeList.add(c.station);
                    probeUrls.add(UpdateLogic.normalizeUrl(c.station.url));
                }
                int candidateCount = probeList.size();
                for (Stations.Station p : previous) {
                    if (favIds.contains(p.id)
                            && !probeUrls.contains(UpdateLogic.normalizeUrl(p.url))) {
                        probeList.add(p);
                        probeUrls.add(UpdateLogic.normalizeUrl(p.url));
                    }
                }
                final boolean[] ok = new boolean[probeList.size()];
                final AtomicInteger done = new AtomicInteger(0);
                final AtomicInteger workingCount = new AtomicInteger(0);
                ExecutorService pool = Executors.newFixedThreadPool(6);
                List<Future<?>> futures = new ArrayList<Future<?>>();
                for (int i = 0; i < probeList.size(); i++) {
                    final int idx = i;
                    futures.add(pool.submit(new Runnable() {
                        @Override public void run() {
                            if (!updateCancelled) {
                                ok[idx] = probeStation(probeList.get(idx).url);
                                if (ok[idx] && idx < candidateCount)
                                    workingCount.incrementAndGet();
                            }
                            final int d = done.incrementAndGet();
                            final int w = workingCount.get();
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    bar.setIndeterminate(false);
                                    bar.setMax(probeList.size());
                                    bar.setProgress(d);
                                    status.setText("جارٍ فحص المحطات… " + d + " من "
                                            + probeList.size()
                                            + "\nوُجدت حتى الآن " + w + " محطة شغالة");
                                }
                            });
                        }
                    }));
                }
                pool.shutdown();
                for (Future<?> f : futures) {
                    try { f.get(); } catch (Exception ignored) {}
                }
                if (updateCancelled) { finishUpdate(dialog, null); return; }

                List<Stations.Station> working = new ArrayList<Stations.Station>();
                Set<String> failedUrls = new HashSet<String>();
                for (int i = 0; i < probeList.size(); i++) {
                    if (ok[i]) {
                        if (i < candidateCount) working.add(probeList.get(i));
                    } else {
                        failedUrls.add(UpdateLogic.normalizeUrl(probeList.get(i).url));
                    }
                }
                if (working.isEmpty()) {
                    finishUpdate(dialog,
                            "فحصت " + candidateCount + " محطة وولا واحدة ردّت ببث شغال. "
                                    + "ممكن النت ضعيف دلوقتي — قائمتك الحالية زي ما هي، "
                                    + "جرّب تاني بعد شوية.");
                    return;
                }
                UpdateLogic.MergeResult merged =
                        UpdateLogic.merge(previous, working, favIds, failedUrls);
                StationStore.saveAutoUpdate(MainActivity.this, merged.stations);
                final String summary = "خلص التحديث ✅\n"
                        + "فحصت " + candidateCount + " محطة، لقيت " + working.size()
                        + " شغالة واتحفظت كلها لوحدها في قائمتك.\n"
                        + (merged.removedOld > 0
                                ? "وشلت " + merged.removedOld + " محطة قديمة ما عادتش شغالة.\n"
                                : "")
                        + (merged.keptFavorites > 0
                                ? "ومفضلتك محفوظة زي ما هي (اللي فشل فحصها متعلمة ⚠ قد لا تعمل).\n"
                                : "")
                        + "قائمتك دلوقتي " + merged.stations.size() + " محطة.";
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        refreshList();
                        refreshRecents();
                        refreshLastUpdate();
                    }
                });
                finishUpdate(dialog, summary);
            }
        }).start();
    }

    /** إنهاء التحديث: إغلاق حوار التقدم وإظهار النتيجة (أو رسالة الإلغاء). */
    private void finishUpdate(final AlertDialog dialog, final String message) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                updating = false;
                if (dialog.isShowing()) dialog.dismiss();
                if (message == null) {
                    Toast.makeText(MainActivity.this,
                            "اتلغى التحديث، وقائمتك الحالية زي ما هي",
                            Toast.LENGTH_LONG).show();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("🔄 تحديث المحطات")
                            .setMessage(message)
                            .setPositiveButton("تمام", null)
                            .show();
                }
            }
        });
    }


    private String arabicCountry(String country) {
        if ("Egypt".equalsIgnoreCase(country)) return "مصر";
        if ("Saudi Arabia".equalsIgnoreCase(country)) return "السعودية";
        if ("United Arab Emirates".equalsIgnoreCase(country)) return "الإمارات";
        if ("Kuwait".equalsIgnoreCase(country)) return "الكويت";
        if ("Qatar".equalsIgnoreCase(country)) return "قطر";
        if ("Jordan".equalsIgnoreCase(country)) return "الأردن";
        if ("Lebanon".equalsIgnoreCase(country)) return "لبنان";
        if ("Syria".equalsIgnoreCase(country)) return "سوريا";
        if ("Morocco".equalsIgnoreCase(country)) return "المغرب";
        if ("Algeria".equalsIgnoreCase(country)) return "الجزائر";
        if ("Tunisia".equalsIgnoreCase(country)) return "تونس";
        if ("Libya".equalsIgnoreCase(country)) return "ليبيا";
        if ("Iraq".equalsIgnoreCase(country)) return "العراق";
        if ("Palestine".equalsIgnoreCase(country)) return "فلسطين";
        if ("Yemen".equalsIgnoreCase(country)) return "اليمن";
        if ("Sudan".equalsIgnoreCase(country)) return "السودان";
        if ("Oman".equalsIgnoreCase(country)) return "عُمان";
        if ("Bahrain".equalsIgnoreCase(country)) return "البحرين";
        return country;
    }

    private void playStation(Stations.Station s) {
        Intent i = new Intent(this, RadioService.class)
                .setAction(RadioService.ACTION_PLAY)
                .putExtra(RadioService.EXTRA_STATION, s.id)
                .putExtra(RadioService.EXTRA_NAME, s.name)
                .putExtra(RadioService.EXTRA_INFO, s.info)
                .putExtra(RadioService.EXTRA_URL, s.url)
                .putExtra(RadioService.EXTRA_CATEGORY, s.category);
        startForegroundService(i);
    }

    private void sendService(String action, String stationId, int minutes) {
        Intent i = new Intent(this, RadioService.class).setAction(action);
        if (stationId != null) i.putExtra(RadioService.EXTRA_STATION, stationId);
        i.putExtra(RadioService.EXTRA_MINUTES, minutes);
        if (RadioService.ACTION_PLAY.equals(action)
                || RadioService.ACTION_NEXT.equals(action)
                || RadioService.ACTION_PREV.equals(action)
                || RadioService.ACTION_TOGGLE.equals(action)) startForegroundService(i);
        else startService(i);
    }

    private void refreshList() {
        try { refreshListInternal(); } catch (Throwable t) {
            if (shown == null) shown = new ArrayList<Stations.Station>();
            if (adapter != null) adapter.notifyDataSetChanged();
        }
    }
    private void refreshListInternal() {
        String q = search == null ? "" : search.getText().toString().trim();
        // فلترة صارمة: التبويب لتصنيفه فقط، المفضلة وحدها، البحث داخل النتيجة
        shown = UpdateLogic.filterStations(
                StationStore.all(this), category, favOnly, favorites, q);
        if (search != null) {
            search.setHint(favOnly ? "ابحث في المفضلة…"
                    : "الكل".equals(category) ? "ابحث عن محطة…"
                    : "ابحث في " + category + "…");
        }
        buildTabs(); // تحديث أعداد التبويبات
        if (emptyText != null) {
            if (shown.isEmpty()) {
                if (!q.isEmpty())
                    emptyText.setText("لا توجد محطة مطابقة لـ«" + q + "» في "
                            + (favOnly ? "المفضلة" : "تبويب «" + category + "»")
                            + ".\nجرّب اسمًا آخر أو تبويب «الكل».");
                else if (favOnly)
                    emptyText.setText("لسه ما عندكش محطات مفضلة ★\n"
                            + "دوس نجمة أي محطة عشان تظهر هنا.");
                else
                    emptyText.setText("لا توجد محطات في تبويب «" + category
                            + "» حاليًا.\nجرّب «تحديث المحطات تلقائيًا» أو تبويب «الكل».");
                emptyText.setVisibility(View.VISIBLE);
            } else {
                emptyText.setVisibility(View.GONE);
            }
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void updateNowPlaying() {
        try { updateNowPlayingInternal(); } catch (Throwable ignored) {}
    }
    private void updateNowPlayingInternal() {
        if (nowName == null || nowStatus == null || playBtn == null) return;
        Stations.Station cur = RadioService.getCurrent();
        RadioService.State st = RadioService.getState();
        if (cur == null || st == RadioService.State.IDLE) {
            Stations.Station last = StationStore.lastStation(this);
            if (last != null) {
                nowName.setText(last.name);
                nowStatus.setText("آخر محطة سمعتها — اضغط ▶ للاستماع");
                playBtn.setText("▶");
                playBtn.setContentDescription("تشغيل آخر محطة");
            } else {
                nowName.setText("اختر محطة للبدء");
                nowStatus.setText("اضغط على أي محطة في القائمة");
                playBtn.setText("▶");
                playBtn.setContentDescription("تشغيل");
            }
            nowTitleView.setVisibility(View.GONE);
            progress.setVisibility(View.GONE);
            return;
        }
        nowName.setText(cur.name);
        String title = RadioService.getNowTitle();
        if (st == RadioService.State.PLAYING && !title.isEmpty()) {
            nowTitleView.setText("🎵 " + title);
            nowTitleView.setVisibility(View.VISIBLE);
        } else {
            nowTitleView.setVisibility(View.GONE);
        }
        String status;
        switch (st) {
            case PLAYING: status = "يُذاع الآن • " + cur.info; break;
            case BUFFERING: status = "جارٍ التحميل…"; break;
            case RECONNECTING:
                status = "انقطع الاتصال… جارٍ إعادة الاتصال تلقائيًا (محاولة "
                        + RadioService.getRetryAttempt() + ")";
                break;
            case PAUSED: status = "متوقف مؤقتًا"; break;
            case ERROR: status = RadioService.getErrorText(); break;
            default: status = cur.info; break;
        }
        if (RadioService.getSleepMinutes() > 0)
            status += " • 🌙 يتوقف بعد " + RadioService.getSleepMinutes() + " دقيقة";
        nowStatus.setText(status);
        progress.setVisibility(st == RadioService.State.BUFFERING
                || st == RadioService.State.RECONNECTING ? View.VISIBLE : View.GONE);
        if (st == RadioService.State.PLAYING || st == RadioService.State.BUFFERING
                || st == RadioService.State.RECONNECTING) {
            playBtn.setText("⏸");
            playBtn.setContentDescription("إيقاف مؤقت");
        } else if (st == RadioService.State.ERROR) {
            playBtn.setText("↻");
            playBtn.setContentDescription("إعادة المحاولة");
        } else {
            playBtn.setText("▶");
            playBtn.setContentDescription("تشغيل");
        }
    }

    private class StationAdapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int pos) { return shown.get(pos); }
        public long getItemId(int pos) { return pos; }
        public View getView(int pos, View convertView, ViewGroup parent) {
            final Stations.Station s = shown.get(pos);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            boolean isCurrent = RadioService.getCurrent() != null
                    && RadioService.getCurrent().id.equals(s.id)
                    && RadioService.getState() != RadioService.State.IDLE;
            row.setBackground(rounded(isCurrent ? blend(CARD, ACCENT) : CARD, dp(14)));
            row.setPadding(dp(14), dp(10), dp(6), dp(10));

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(MainActivity.this);
            name.setText((isCurrent ? "🔊 " : "") + s.name);
            name.setTextSize(fs(16));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(isCurrent ? ACCENT : TEXT);
            TextView info = new TextView(MainActivity.this);
            info.setText(((s.info == null || s.info.isEmpty()) ? "" : s.info + " • ") + s.category
                    + (s.maybeBroken ? " • ⚠ قد لا تعمل" : ""));
            info.setTextSize(fs(12));
            info.setSingleLine(true);
            info.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.setTextColor(MUTED);
            texts.addView(name);
            texts.addView(info);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button star = new Button(MainActivity.this);
            boolean fav = favorites != null && favorites.contains(s.id);
            star.setText(fav ? "★" : "☆");
            star.setTextSize(22);
            star.setTextColor(fav ? ACCENT : MUTED);
            star.setBackgroundColor(Color.TRANSPARENT);
            star.setContentDescription(fav ? "إزالة من المفضلة" : "إضافة إلى المفضلة");
            star.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (favorites.contains(s.id)) {
                        favorites.remove(s.id);
                        StationStore.removeFavoriteSnapshot(MainActivity.this, s.id);
                    } else {
                        favorites.add(s.id);
                        StationStore.saveFavoriteSnapshot(MainActivity.this, s);
                    }
                    StationStore.saveFavorites(MainActivity.this, favorites);
                    refreshList();
                }
            });
            row.addView(star, new LinearLayout.LayoutParams(dp(48), dp(48)));

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { playStation(s); }
            });
            if (s.custom) {
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("حذف المحطة المحفوظة؟")
                                .setMessage("سيتم حذف «" + s.name + "» من قائمتك.")
                                .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        StationStore.removeCustom(MainActivity.this, s.id);
                                        favorites.remove(s.id);
                                        StationStore.saveFavorites(MainActivity.this, favorites);
                                        refreshList(); refreshRecents();
                                    }
                                })
                                .setNegativeButton("إلغاء", null)
                                .show();
                        return true;
                    }
                });
            }
            return row;
        }
    }

    private int blend(int base, int accent) {
        return Color.rgb(
                (Color.red(base) * 3 + Color.red(accent)) / 4,
                (Color.green(base) * 3 + Color.green(accent)) / 4,
                (Color.blue(base) * 3 + Color.blue(accent)) / 4);
    }

    private Button bigButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(fs(16));
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.BLACK);
        b.setBackground(rounded(ACCENT, dp(14)));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setMinHeight(dp(44));
        return b;
    }

    /** زر أيقونة صغير ثابت الحجم (يُضبط حجمه من التخطيط). */
    private Button iconButton(String text, String description) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(18);
        b.setTextColor(TEXT);
        b.setBackground(rounded(CARD, dp(12)));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setContentDescription(description);
        return b;
    }

    /** زر شريحة مدمج للتبويبات والمفضلة وآخر المحطات. */
    private Button chipButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(fs(14));
        b.setTextColor(TEXT);
        b.setBackground(rounded(CARD, dp(18)));
        b.setPadding(dp(14), dp(4), dp(14), dp(4));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setSingleLine(true);
        return b;
    }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(fs(15));
        b.setTextColor(TEXT);
        b.setBackground(rounded(CARD, dp(12)));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setMinHeight(dp(44));
        return b;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
