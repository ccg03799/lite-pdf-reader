package com.litepdf.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_OPEN_PDF = 1001;
    private static final int REQ_PICK_IMAGES = 1002;
    private static final int REQ_SAVE_PDF = 1003;
    private static final int REQ_SCAN_CAMERA = 1004;
    private static final int REQ_MERGE_PICK = 1005;
    private static final int REQ_MERGE_SAVE = 1006;
    private static final int REQ_EXTRACT_PICK = 1007;
    private static final int REQ_EXTRACT_SAVE = 1008;
    private static final int REQ_SIGN_SAVE = 1009;
    private static final int REQ_PICK_IMAGES_SMART = 1010;

    private static final String PREFS_NAME = "litepdf_prefs";
    private static final String KEY_NIGHT_MODE = "night_mode";
    private static final String KEY_CONTINUOUS = "continuous_mode";
    private static final String KEY_RTL_MODE = "rtl_mode";
    private static final String KEY_VOL_NAV = "volume_nav";
    private static final String KEY_RECENTS = "recent_uris";
    private static final String KEY_PINNED = "pinned_uris";
    private static final String KEY_PAGE_PREFIX = "page_";
    private static final String KEY_NAME_PREFIX = "name_";
    private static final String KEY_BOOKMARK_PREFIX = "bm_";
    private static final String KEY_DEFAULT_PROMPT_SHOWN = "default_prompt_shown";
    private static final int MAX_RECENTS = 25;

    private static final ColorMatrixColorFilter NIGHT_FILTER = new ColorMatrixColorFilter(new ColorMatrix(new float[]{
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
    }));

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final List<Uri> pendingImageUris = new ArrayList<>();
    private final List<Uri> pendingMergeUris = new ArrayList<>();
    private Uri pendingExtractSrcUri;
    private Set<Integer> pendingExtractPages;
    private boolean pendingExtractDeleteMode = false;
    private Bitmap pendingSignatureBmp;
    private int pendingSignaturePos = 0;

    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private Uri currentUri;
    private String currentName = "";
    private int currentPage = 0;
    private int pageCount = 0;
    private boolean nightMode = false;
    private boolean continuousMode = false;
    private boolean rtlMode = false;
    private boolean volumeNav = true;
    private boolean controlsVisible = true;
    private Bitmap currentBitmap;
    private float appBrightness = -1f; // -1 = system default

    private LruCache<Integer, Bitmap> pageCache;
    private ContinuousAdapter continuousAdapter;
    private String searchQuery = "";

    private FrameLayout rootLayout;
    private View homeContainer;
    private View readerContainer;
    private LinearLayout recentListContainer;
    private TextView appTitleView;
    private TextView subtitleView;
    private TextView recentTitleView;
    private TextView homeNightBtn;
    private EditText searchInput;

    private ZoomablePageView pageView;
    private ListView continuousListView;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private TextView titleView;
    private TextView bookmarkBtn;
    private TextView pageIndicator;
    private SeekBar seekBar;
    private TextView prevBtn;
    private TextView nextBtn;
    private FrameLayout readerBg;

    private boolean isRendering = false;
    private int pendingPage = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        nightMode = prefs.getBoolean(KEY_NIGHT_MODE, false);
        continuousMode = prefs.getBoolean(KEY_CONTINUOUS, false);
        rtlMode = prefs.getBoolean(KEY_RTL_MODE, false);
        volumeNav = prefs.getBoolean(KEY_VOL_NAV, true);

        int maxMemKb = (int) (Runtime.getRuntime().maxMemory() / 1024);
        int cacheSize = Math.max(4096, maxMemKb / 8);
        pageCache = new LruCache<Integer, Bitmap>(cacheSize) {
            @Override
            protected int sizeOf(Integer key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };

        rootLayout = new FrameLayout(this);
        buildHomeView();
        buildReaderView();
        rootLayout.addView(homeContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rootLayout.addView(readerContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);
        applyThemeColors();

        if (!handleIncomingIntent(getIntent())) {
            showHome();
            maybePromptSetDefault();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private boolean handleIncomingIntent(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction())) {
            Uri uri = intent.getData();
            if (uri != null) {
                openPdfUri(uri, false);
                return true;
            }
        }
        return false;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private GradientDrawable roundedRect(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private void buildHomeView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        homeContainer = scroll;

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(18), dp(22), dp(18), dp(24));
        scroll.addView(layout, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Top Bar: App logo + Name + Night toggle
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(0, 0, 0, dp(18));

        TextView badge = new TextView(this);
        badge.setText("PDF");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedRect(Color.parseColor("#DC2626"), 12));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        badgeLp.setMarginEnd(dp(12));
        topRow.addView(badge, badgeLp);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);

        appTitleView = new TextView(this);
        appTitleView.setText(R.string.app_name);
        appTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        appTitleView.setTypeface(null, Typeface.BOLD);
        titleWrap.addView(appTitleView);

        subtitleView = new TextView(this);
        subtitleView.setText(R.string.home_subtitle);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titleWrap.addView(subtitleView);

        topRow.addView(titleWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        homeNightBtn = new TextView(this);
        homeNightBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        homeNightBtn.setGravity(Gravity.CENTER);
        homeNightBtn.setOnClickListener(v -> {
            nightMode = !nightMode;
            prefs.edit().putBoolean(KEY_NIGHT_MODE, nightMode).apply();
            applyThemeColors();
        });
        topRow.addView(homeNightBtn, new LinearLayout.LayoutParams(dp(42), dp(42)));

        layout.addView(topRow);

        // Primary CTA: Open PDF
        Button openBtn = new Button(this);
        openBtn.setText(R.string.open_pdf);
        openBtn.setTextColor(Color.WHITE);
        openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        openBtn.setTypeface(null, Typeface.BOLD);
        openBtn.setAllCaps(false);
        openBtn.setBackground(roundedRect(Color.parseColor("#DC2626"), 14));
        openBtn.setPadding(dp(20), dp(14), dp(20), dp(14));
        openBtn.setOnClickListener(v -> launchFilePicker());
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.bottomMargin = dp(10);
        layout.addView(openBtn, btnLp);

        // Easy 3-button quick tools row
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams toolsRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolsRowLp.bottomMargin = dp(18);

        toolsRow.addView(makeHomeCard("📷", getString(R.string.scan_camera), "#0284C7",
                v -> startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN_CAMERA)),
                makeCardLp(0, 4));
        toolsRow.addView(makeHomeCard("🖼", getString(R.string.images_to_pdf), "#334155",
                v -> showImagesSourceDialog()),
                makeCardLp(4, 4));
        toolsRow.addView(makeHomeCard("🧰", getString(R.string.pdf_tools), "#475569",
                v -> showPdfToolsDialog()),
                makeCardLp(4, 0));

        layout.addView(toolsRow, toolsRowLp);

        // Search bar
        searchInput = new EditText(this);
        searchInput.setHint(R.string.search_hint);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                refreshRecentList();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.bottomMargin = dp(14);
        layout.addView(searchInput, searchLp);

        // Recent section header
        LinearLayout recentHeader = new LinearLayout(this);
        recentHeader.setOrientation(LinearLayout.HORIZONTAL);
        recentHeader.setGravity(Gravity.CENTER_VERTICAL);
        recentHeader.setPadding(dp(4), 0, dp(4), dp(8));

        recentTitleView = new TextView(this);
        recentTitleView.setText(R.string.recent_files);
        recentTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        recentTitleView.setTypeface(null, Typeface.BOLD);
        recentHeader.addView(recentTitleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearBtn = new TextView(this);
        clearBtn.setText(R.string.clear_recent);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearBtn.setTextColor(Color.parseColor("#DC2626"));
        clearBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        clearBtn.setOnClickListener(v -> clearUnpinnedRecents());
        recentHeader.addView(clearBtn);

        layout.addView(recentHeader);

        recentListContainer = new LinearLayout(this);
        recentListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(recentListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout.LayoutParams makeCardLp(int startDp, int endDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(dp(startDp));
        lp.setMarginEnd(dp(endDp));
        return lp;
    }

    private View makeHomeCard(String icon, String label, String colorHex, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(roundedRect(Color.parseColor(colorHex), 12));
        card.setPadding(dp(6), dp(12), dp(6), dp(12));
        card.setOnClickListener(onClick);

        TextView ic = new TextView(this);
        ic.setText(icon);
        ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        ic.setGravity(Gravity.CENTER);
        card.addView(ic);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(4), 0, 0);
        card.addView(tv);
        return card;
    }

    private void buildReaderView() {
        readerBg = new FrameLayout(this);
        readerContainer = readerBg;

        // Page-by-page zoomable view
        pageView = new ZoomablePageView(this);
        pageView.setOnPageInteractionListener(new ZoomablePageView.OnPageInteractionListener() {
            @Override
            public void onSingleTap() {
                toggleControls();
            }
            @Override
            public void onSwipeNext() {
                goToPage(currentPage + (rtlMode ? -1 : 1));
            }
            @Override
            public void onSwipePrev() {
                goToPage(currentPage + (rtlMode ? 1 : -1));
            }
        });
        readerBg.addView(pageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Continuous vertical scroll ListView
        continuousListView = new ListView(this);
        continuousListView.setDivider(null);
        continuousListView.setDividerHeight(dp(8));
        continuousListView.setClipToPadding(false);
        continuousListView.setPadding(0, dp(56), 0, dp(72));
        continuousAdapter = new ContinuousAdapter();
        continuousListView.setAdapter(continuousAdapter);
        continuousListView.setOnItemClickListener((parent, view, position, id) -> toggleControls());
        continuousListView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {}
            @Override
            public void onScroll(AbsListView view, int firstVisible, int visibleCount, int totalCount) {
                if (continuousMode && totalCount > 0) {
                    int pos = firstVisible;
                    if (pos != currentPage && pos >= 0 && pos < pageCount) {
                        currentPage = pos;
                        saveCurrentPagePref();
                        updateNavUi();
                    }
                }
            }
        });
        readerBg.addView(continuousListView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#E61E293B"));
        topBar.setPadding(dp(8), dp(8), dp(8), dp(8));

        TextView backBtn = makeToolbarButton("←");
        backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        backBtn.setOnClickListener(v -> showHome());
        topBar.addView(backBtn);

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleView.setPadding(dp(6), 0, dp(6), 0);
        topBar.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        bookmarkBtn = makeToolbarButton("☆");
        bookmarkBtn.setOnClickListener(v -> toggleBookmarkCurrentPage());
        topBar.addView(bookmarkBtn);

        TextView moreBtn = makeToolbarButton("⋮");
        moreBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        moreBtn.setOnClickListener(v -> showReaderMenu());
        topBar.addView(moreBtn);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        readerBg.addView(topBar, topLp);

        // Bottom Bar
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(Color.parseColor("#E61E293B"));
        bottomBar.setPadding(dp(12), dp(8), dp(12), dp(10));

        seekBar = new SeekBar(this);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && pageCount > 0) {
                    pageIndicator.setText((progress + 1) + " / " + pageCount);
                }
            }
            @Override
            public void onStartTrackingTouch(SeekBar bar) {}
            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                goToPage(bar.getProgress());
            }
        });
        bottomBar.addView(seekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.setPadding(0, dp(4), 0, 0);

        prevBtn = new TextView(this);
        prevBtn.setText(R.string.prev_page);
        prevBtn.setTextColor(Color.WHITE);
        prevBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        prevBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        prevBtn.setBackground(roundedRect(Color.parseColor("#334155"), 8));
        prevBtn.setOnClickListener(v -> goToPage(currentPage - 1));
        navRow.addView(prevBtn);

        pageIndicator = new TextView(this);
        pageIndicator.setText("0 / 0");
        pageIndicator.setTextColor(Color.WHITE);
        pageIndicator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pageIndicator.setTypeface(null, Typeface.BOLD);
        pageIndicator.setGravity(Gravity.CENTER);
        pageIndicator.setPadding(dp(12), dp(8), dp(12), dp(8));
        pageIndicator.setOnClickListener(v -> showJumpToPageDialog());
        navRow.addView(pageIndicator, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        nextBtn = new TextView(this);
        nextBtn.setText(R.string.next_page);
        nextBtn.setTextColor(Color.WHITE);
        nextBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nextBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        nextBtn.setBackground(roundedRect(Color.parseColor("#334155"), 8));
        nextBtn.setOnClickListener(v -> goToPage(currentPage + 1));
        navRow.addView(nextBtn);

        bottomBar.addView(navRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        readerBg.addView(bottomBar, botLp);
    }

    private TextView makeToolbarButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(6), dp(10), dp(6));
        return tv;
    }

    private void applyThemeColors() {
        pageView.setNightMode(nightMode);
        readerBg.setBackgroundColor(nightMode ? Color.parseColor("#0B0F19") : Color.parseColor("#E2E8F0"));
        homeContainer.setBackgroundColor(nightMode ? Color.parseColor("#0F172A") : Color.parseColor("#F8FAFC"));

        int textPrimary = nightMode ? Color.parseColor("#F8FAFC") : Color.parseColor("#0F172A");
        int textSecondary = nightMode ? Color.parseColor("#94A3B8") : Color.parseColor("#64748B");
        int inputBg = nightMode ? Color.parseColor("#1E293B") : Color.WHITE;

        if (appTitleView != null) appTitleView.setTextColor(textPrimary);
        if (subtitleView != null) subtitleView.setTextColor(textSecondary);
        if (recentTitleView != null) recentTitleView.setTextColor(nightMode ? Color.parseColor("#CBD5E1") : Color.parseColor("#334155"));
        if (homeNightBtn != null) {
            homeNightBtn.setText(nightMode ? "☀" : "☾");
            homeNightBtn.setTextColor(textPrimary);
            homeNightBtn.setBackground(roundedRect(inputBg, 12));
        }
        if (searchInput != null) {
            searchInput.setBackground(roundedRect(inputBg, 12));
            searchInput.setTextColor(textPrimary);
            searchInput.setHintTextColor(textSecondary);
        }
        if (continuousAdapter != null) {
            continuousAdapter.notifyDataSetChanged();
        }
        refreshRecentList();
    }

    private void updateReaderModeVisibility() {
        if (continuousMode) {
            pageView.setVisibility(View.GONE);
            continuousListView.setVisibility(View.VISIBLE);
            continuousAdapter.notifyDataSetChanged();
            continuousListView.setSelection(currentPage);
        } else {
            continuousListView.setVisibility(View.GONE);
            pageView.setVisibility(View.VISIBLE);
            renderPage(currentPage);
        }
    }

    private void showHome() {
        closePdf();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setScreenBrightness(-1f);
        homeContainer.setVisibility(View.VISIBLE);
        readerContainer.setVisibility(View.GONE);
        refreshRecentList();
    }

    private void showReader() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (appBrightness >= 0f) setScreenBrightness(appBrightness);
        homeContainer.setVisibility(View.GONE);
        readerContainer.setVisibility(View.VISIBLE);
        controlsVisible = true;
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        updateReaderModeVisibility();
    }

    private void toggleControls() {
        controlsVisible = !controlsVisible;
        int vis = controlsVisible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
    }

    private void setScreenBrightness(float value) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = value;
        getWindow().setAttributes(lp);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (volumeNav && readerContainer.getVisibility() == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                goToPage(currentPage + 1);
                return true;
            } else if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                goToPage(currentPage - 1);
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---- Dialogs & Menus ----

    private void showImagesSourceDialog() {
        String[] opts = {
                "قص ذكي وتعديل (زي CamScanner)",
                "تحويل سريع مباشر إلى PDF"
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.images_to_pdf)
                .setItems(opts, (d, which) -> launchImagePicker(which == 0))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showPdfToolsDialog() {
        String[] opts = {
                getString(R.string.merge_pdfs) + " (ملفين أو أكثر)",
                getString(R.string.extract_delete_pages),
                getString(R.string.default_dialog_title)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.pdf_tools)
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        launchMergePicker();
                    } else if (which == 1) {
                        launchExtractPicker();
                    } else {
                        openDefaultSettings();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showReaderMenu() {
        String[] items = {
                (nightMode ? "☑ " : "☐ ") + "الوضع الليلي",
                (continuousMode ? "☑ " : "☐ ") + "تمرير عمودي متواصل",
                (rtlMode ? "☑ " : "☐ ") + "اتجاه القراءة عربي (RTL)",
                (volumeNav ? "☑ " : "☐ ") + "أزرار الصوت لتقليب الصفحات",
                "سطوع الشاشة",
                "الإشارات المرجعية (" + getBookmarks(currentUri).size() + ")",
                "توقيع على الصفحة الحالية",
                "استخراج / حذف صفحات",
                "مشاركة الصفحة كصورة",
                "مشاركة ملف PDF بالكامل"
        };
        new AlertDialog.Builder(this)
                .setTitle("خيارات القراءة")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            nightMode = !nightMode;
                            prefs.edit().putBoolean(KEY_NIGHT_MODE, nightMode).apply();
                            applyThemeColors();
                            break;
                        case 1:
                            continuousMode = !continuousMode;
                            prefs.edit().putBoolean(KEY_CONTINUOUS, continuousMode).apply();
                            updateReaderModeVisibility();
                            break;
                        case 2:
                            rtlMode = !rtlMode;
                            prefs.edit().putBoolean(KEY_RTL_MODE, rtlMode).apply();
                            Toast.makeText(this, rtlMode ? "تم تفعيل الاتجاه العربي (RTL)" : "تم تفعيل الاتجاه الافتراضي", Toast.LENGTH_SHORT).show();
                            break;
                        case 3:
                            volumeNav = !volumeNav;
                            prefs.edit().putBoolean(KEY_VOL_NAV, volumeNav).apply();
                            break;
                        case 4:
                            showBrightnessDialog();
                            break;
                        case 5:
                            showBookmarksDialog();
                            break;
                        case 6:
                            showSignatureDialog();
                            break;
                        case 7:
                            if (currentUri != null) {
                                showExtractDeleteDialog(currentUri, pageCount);
                            }
                            break;
                        case 8:
                            shareCurrentPageAsImage();
                            break;
                        case 9:
                            shareCurrentPdf();
                            break;
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showBrightnessDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(14), dp(22), dp(8));

        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(appBrightness < 0f ? 60 : Math.round(appBrightness * 100f));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int p, boolean fromUser) {
                appBrightness = Math.max(0.05f, p / 100f);
                setScreenBrightness(appBrightness);
            }
            @Override
            public void onStartTrackingTouch(SeekBar bar) {}
            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        box.addView(sb);

        new AlertDialog.Builder(this)
                .setTitle(R.string.brightness)
                .setView(box)
                .setPositiveButton("تم", null)
                .setNeutralButton("تلقائي", (d, w) -> {
                    appBrightness = -1f;
                    setScreenBrightness(-1f);
                })
                .show();
    }

    private void showSignatureDialog() {
        if (currentUri == null) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));

        TextView tip = new TextView(this);
        tip.setText("ارسم توقيعك بصباعك بالأسفل:");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tip.setPadding(0, 0, 0, dp(8));
        box.addView(tip);

        SignatureView sigView = new SignatureView(this);
        sigView.setBackground(roundedRect(Color.WHITE, 8));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190));
        box.addView(sigView, slp);

        new AlertDialog.Builder(this)
                .setTitle(R.string.add_signature)
                .setView(box)
                .setPositiveButton("حفظ التوقيع", (d, w) -> {
                    if (!sigView.hasSignature()) {
                        Toast.makeText(this, "ارسم التوقيع أولاً", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    pendingSignatureBmp = sigView.exportBitmap();
                    chooseSignaturePosition();
                })
                .setNeutralButton("مسح", (d, w) -> showSignatureDialog())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseSignaturePosition() {
        String[] pos = {"أسفل اليمين", "أسفل المنتصف", "أسفل اليسار"};
        new AlertDialog.Builder(this)
                .setTitle("مكان التوقيع في صفحة " + (currentPage + 1))
                .setItems(pos, (d, which) -> {
                    pendingSignaturePos = which;
                    launchSavePdfIntent(REQ_SIGN_SAVE, "signed_" + cleanBaseName(currentName) + ".pdf");
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showExtractDeleteDialog(final Uri srcUri, final int totalPages) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), 0);

        TextView msg = new TextView(this);
        msg.setText("إجمالي الصفحات: " + totalPages + "\nاكتب أرقام الصفحات مثل: 1,3,5-8");
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        msg.setPadding(0, 0, 0, dp(8));
        box.addView(msg);

        EditText input = new EditText(this);
        input.setHint("مثال: 1,3,5-8");
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle(R.string.extract_delete_pages)
                .setView(box)
                .setPositiveButton("استخراج الصفحات", (d, w) -> {
                    Set<Integer> pages = PdfTools.parsePageRange(input.getText().toString(), totalPages);
                    if (pages.isEmpty()) {
                        Toast.makeText(this, "أدخل أرقام صفحات صحيحة", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    pendingExtractSrcUri = srcUri;
                    pendingExtractPages = pages;
                    pendingExtractDeleteMode = false;
                    launchSavePdfIntent(REQ_EXTRACT_SAVE, "extracted.pdf");
                })
                .setNeutralButton("حذف الصفحات", (d, w) -> {
                    Set<Integer> pages = PdfTools.parsePageRange(input.getText().toString(), totalPages);
                    if (pages.isEmpty() || pages.size() >= totalPages) {
                        Toast.makeText(this, "أدخل أرقام صحيحة (لا يمكن حذف كل الصفحات)", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    pendingExtractSrcUri = srcUri;
                    pendingExtractPages = pages;
                    pendingExtractDeleteMode = true;
                    launchSavePdfIntent(REQ_EXTRACT_SAVE, "trimmed.pdf");
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- File Pickers & Activity Results ----

    private void launchFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_OPEN_PDF);
        } catch (Exception e) {
            Toast.makeText(this, R.string.error_open_pdf, Toast.LENGTH_SHORT).show();
        }
    }

    private void launchImagePicker(boolean smartCrop) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, smartCrop ? REQ_PICK_IMAGES_SMART : REQ_PICK_IMAGES);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void launchMergePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_MERGE_PICK);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void launchExtractPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_EXTRACT_PICK);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void launchSavePdfIntent(int reqCode, String defaultName) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, defaultName);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, reqCode);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private List<Uri> collectUrisFromIntent(Intent data) {
        List<Uri> list = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) list.add(u);
            }
        } else if (data.getData() != null) {
            list.add(data.getData());
        }
        return list;
    }

    private void persistUri(Intent data, Uri uri) {
        try {
            int flags = data.getFlags()
                    & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            getContentResolver().takePersistableUriPermission(uri, flags);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;

        if (requestCode == REQ_OPEN_PDF) {
            Uri uri = data.getData();
            if (uri != null) {
                persistUri(data, uri);
                openPdfUri(uri, true);
            }
        } else if (requestCode == REQ_PICK_IMAGES) {
            pendingImageUris.clear();
            pendingImageUris.addAll(collectUrisFromIntent(data));
            if (pendingImageUris.isEmpty()) {
                Toast.makeText(this, R.string.no_images_selected, Toast.LENGTH_SHORT).show();
            } else {
                String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
                launchSavePdfIntent(REQ_SAVE_PDF, "images_" + ts + ".pdf");
            }
        } else if (requestCode == REQ_PICK_IMAGES_SMART) {
            List<Uri> uris = collectUrisFromIntent(data);
            if (uris.isEmpty()) {
                Toast.makeText(this, R.string.no_images_selected, Toast.LENGTH_SHORT).show();
            } else {
                ArrayList<String> strList = new ArrayList<>();
                for (Uri u : uris) strList.add(u.toString());
                Intent scan = new Intent(this, ScanActivity.class);
                scan.putStringArrayListExtra(ScanActivity.EXTRA_IMAGE_URIS, strList);
                startActivityForResult(scan, REQ_SCAN_CAMERA);
            }
        } else if (requestCode == REQ_SAVE_PDF && data.getData() != null && !pendingImageUris.isEmpty()) {
            Uri dest = data.getData();
            persistUri(data, dest);
            List<Uri> copy = new ArrayList<>(pendingImageUris);
            pendingImageUris.clear();
            convertImagesToPdf(copy, dest);
        } else if (requestCode == REQ_SCAN_CAMERA) {
            String uriStr = data.getStringExtra(ScanActivity.EXTRA_RESULT_PDF_URI);
            if (uriStr != null && !uriStr.isEmpty()) {
                openPdfUri(Uri.parse(uriStr), true);
            }
        } else if (requestCode == REQ_MERGE_PICK) {
            pendingMergeUris.clear();
            pendingMergeUris.addAll(collectUrisFromIntent(data));
            if (pendingMergeUris.size() < 2) {
                Toast.makeText(this, "اختر ملفين PDF أو أكثر للدمج", Toast.LENGTH_SHORT).show();
            } else {
                String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
                launchSavePdfIntent(REQ_MERGE_SAVE, "merged_" + ts + ".pdf");
            }
        } else if (requestCode == REQ_MERGE_SAVE && data.getData() != null && pendingMergeUris.size() >= 2) {
            Uri dest = data.getData();
            persistUri(data, dest);
            List<Uri> copy = new ArrayList<>(pendingMergeUris);
            pendingMergeUris.clear();
            runBackgroundPdfJob(dest, () -> PdfTools.mergePdfs(this, copy, dest));
        } else if (requestCode == REQ_EXTRACT_PICK && data.getData() != null) {
            Uri src = data.getData();
            persistUri(data, src);
            int count = countPagesQuick(src);
            if (count <= 0) {
                Toast.makeText(this, R.string.error_open_pdf, Toast.LENGTH_SHORT).show();
            } else {
                showExtractDeleteDialog(src, count);
            }
        } else if (requestCode == REQ_EXTRACT_SAVE && data.getData() != null && pendingExtractSrcUri != null) {
            Uri dest = data.getData();
            persistUri(data, dest);
            final Uri src = pendingExtractSrcUri;
            final Set<Integer> pages = pendingExtractPages;
            final boolean del = pendingExtractDeleteMode;
            pendingExtractSrcUri = null;
            runBackgroundPdfJob(dest, () -> PdfTools.extractOrDeletePages(this, src, dest, pages, del));
        } else if (requestCode == REQ_SIGN_SAVE && data.getData() != null && currentUri != null && pendingSignatureBmp != null) {
            Uri dest = data.getData();
            persistUri(data, dest);
            final Uri src = currentUri;
            final int pg = currentPage;
            final Bitmap sig = pendingSignatureBmp;
            final int pos = pendingSignaturePos;
            pendingSignatureBmp = null;
            runBackgroundPdfJob(dest, () -> {
                boolean ok = PdfTools.applySignature(this, src, dest, pg, sig, pos);
                sig.recycle();
                return ok;
            });
        }
    }

    private interface PdfJob {
        boolean run();
    }

    private void runBackgroundPdfJob(final Uri destUri, final PdfJob job) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.converting_pdf));
        pd.setCancelable(false);
        pd.show();

        executor.execute(() -> {
            boolean ok = false;
            try {
                ok = job.run();
            } catch (Throwable ignored) {
            }
            final boolean success = ok;
            mainHandler.post(() -> {
                try {
                    if (pd.isShowing()) pd.dismiss();
                } catch (Exception ignored) {
                }
                if (success) {
                    Toast.makeText(this, R.string.convert_success, Toast.LENGTH_SHORT).show();
                    openPdfUri(destUri, true);
                } else {
                    Toast.makeText(this, R.string.convert_error, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private int countPagesQuick(Uri uri) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) return 0;
            r = new PdfRenderer(pfd);
            return r.getPageCount();
        } catch (Exception e) {
            return 0;
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
            if (pfd != null) try { pfd.close(); } catch (Exception ignored) {}
        }
    }

    private String cleanBaseName(String name) {
        if (name == null || name.isEmpty()) return "document";
        if (name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            return name.substring(0, name.length() - 4);
        }
        return name;
    }

    // ---- Quick Image-to-PDF Converter ----

    private void convertImagesToPdf(final List<Uri> imageUris, final Uri destUri) {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage(getString(R.string.converting_pdf));
        progress.setCancelable(false);
        progress.show();

        executor.execute(() -> {
            PdfDocument document = new PdfDocument();
            int pagesCreated = 0;
            boolean success = false;
            try {
                Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                int total = imageUris.size();
                for (int i = 0; i < total; i++) {
                    final int idx = i + 1;
                    mainHandler.post(() -> progress.setMessage(
                            getString(R.string.converting_pdf) + " (" + idx + "/" + total + ")"));
                    Bitmap bmp = decodeImageWithExif(imageUris.get(i), 1800);
                    if (bmp == null) continue;
                    int bw = bmp.getWidth();
                    int bh = bmp.getHeight();
                    int pageW = bw > bh ? 842 : 595;
                    int pageH = bw > bh ? 595 : 842;

                    PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(pageW, pageH, pagesCreated + 1).create();
                    PdfDocument.Page page = document.startPage(pageInfo);
                    Canvas canvas = page.getCanvas();
                    canvas.drawColor(Color.WHITE);
                    float margin = 12f;
                    float scale = Math.min((pageW - margin * 2f) / bw, (pageH - margin * 2f) / bh);
                    float drawW = bw * scale;
                    float drawH = bh * scale;
                    canvas.drawBitmap(bmp, null, new RectF(
                            (pageW - drawW) * 0.5f, (pageH - drawH) * 0.5f,
                            (pageW + drawW) * 0.5f, (pageH + drawH) * 0.5f), paint);
                    document.finishPage(page);
                    bmp.recycle();
                    pagesCreated++;
                }
                if (pagesCreated > 0) {
                    try (OutputStream os = getContentResolver().openOutputStream(destUri)) {
                        if (os != null) {
                            document.writeTo(os);
                            os.flush();
                            success = true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    document.close();
                } catch (Exception ignored) {
                }
            }
            final boolean ok = success;
            mainHandler.post(() -> {
                try {
                    if (progress.isShowing()) progress.dismiss();
                } catch (Exception ignored) {
                }
                if (ok) {
                    Toast.makeText(this, R.string.convert_success, Toast.LENGTH_SHORT).show();
                    openPdfUri(destUri, true);
                } else {
                    Toast.makeText(this, R.string.convert_error, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private Bitmap decodeImageWithExif(Uri uri, int maxSide) {
        ContentResolver cr = getContentResolver();
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        if (Build.VERSION.SDK_INT >= 24) {
            try (InputStream is = cr.openInputStream(uri)) {
                if (is != null) {
                    ExifInterface exif = new ExifInterface(is);
                    orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                }
            } catch (Exception ignored) {
            }
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return null;
            BitmapFactory.decodeStream(is, null, bounds);
        } catch (Exception e) {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sample = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while ((longest / sample) > maxSide) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) return null;
            decoded = BitmapFactory.decodeStream(is, null, opts);
        } catch (Throwable e) {
            return null;
        }
        if (decoded == null) return null;
        int degrees = 0;
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: degrees = 90; break;
            case ExifInterface.ORIENTATION_ROTATE_180: degrees = 180; break;
            case ExifInterface.ORIENTATION_ROTATE_270: degrees = 270; break;
        }
        if (degrees != 0) {
            try {
                Matrix m = new Matrix();
                m.postRotate(degrees);
                Bitmap rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
                if (rotated != decoded) decoded.recycle();
                return rotated;
            } catch (Throwable ignored) {
            }
        }
        return decoded;
    }

    // ---- PDF Reader Core ----

    private void openPdfUri(Uri uri, boolean fromPicker) {
        closePdf();
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) throw new IllegalStateException("Null fd");
            PdfRenderer renderer = new PdfRenderer(pfd);
            if (renderer.getPageCount() <= 0) {
                renderer.close();
                pfd.close();
                throw new IllegalStateException("Empty PDF");
            }
            fileDescriptor = pfd;
            pdfRenderer = renderer;
            currentUri = uri;
            pageCount = renderer.getPageCount();
            String savedName = prefs.getString(KEY_NAME_PREFIX + uri.toString(), null);
            currentName = savedName != null && !savedName.isEmpty() ? savedName : queryDisplayName(uri);
            titleView.setText(currentName);

            int savedPage = prefs.getInt(KEY_PAGE_PREFIX + uri.toString(), 0);
            currentPage = Math.max(0, Math.min(pageCount - 1, savedPage));

            saveRecent(uri, currentName);
            seekBar.setMax(Math.max(0, pageCount - 1));
            pageCache.evictAll();
            showReader();
            updateNavUi();
        } catch (Exception e) {
            Toast.makeText(this, R.string.error_open_pdf, Toast.LENGTH_LONG).show();
            if (readerContainer.getVisibility() != View.VISIBLE) showHome();
        }
    }

    private void goToPage(int index) {
        if (pdfRenderer == null || pageCount <= 0) return;
        int target = Math.max(0, Math.min(pageCount - 1, index));
        if (target == currentPage && !continuousMode && currentBitmap != null) return;
        currentPage = target;
        saveCurrentPagePref();
        updateNavUi();
        if (continuousMode) {
            continuousListView.setSelection(currentPage);
        } else {
            renderPage(currentPage);
        }
    }

    private void saveCurrentPagePref() {
        if (currentUri != null) {
            prefs.edit().putInt(KEY_PAGE_PREFIX + currentUri.toString(), currentPage).apply();
        }
    }

    private void renderPage(int index) {
        if (pdfRenderer == null) return;
        if (isRendering) {
            pendingPage = index;
            return;
        }
        isRendering = true;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        final int targetWidth = Math.max(1080, Math.min(2000, (int) (dm.widthPixels * 1.4f)));

        executor.execute(() -> {
            Bitmap bmp = renderPageBitmap(index, targetWidth);
            mainHandler.post(() -> {
                if (bmp != null) {
                    Bitmap old = currentBitmap;
                    currentBitmap = bmp;
                    pageView.setImageBitmap(bmp);
                    if (old != null && !old.isRecycled()) old.recycle();
                }
                isRendering = false;
                if (pendingPage != -1 && pendingPage != index) {
                    int next = pendingPage;
                    pendingPage = -1;
                    renderPage(next);
                } else {
                    pendingPage = -1;
                }
            });
        });
    }

    private synchronized Bitmap renderPageBitmap(int index, int targetWidth) {
        if (pdfRenderer == null || index < 0 || index >= pageCount) return null;
        PdfRenderer.Page page = null;
        try {
            page = pdfRenderer.openPage(index);
            int pw = page.getWidth();
            int ph = page.getHeight();
            int bw = targetWidth;
            int bh = Math.max(1, Math.round((float) ph * bw / pw));
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            c.drawColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bmp;
        } catch (Throwable t) {
            return null;
        } finally {
            if (page != null) try { page.close(); } catch (Exception ignored) {}
        }
    }

    private class ContinuousAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return pageCount;
        }
        @Override
        public Object getItem(int position) {
            return position;
        }
        @Override
        public long getItemId(int position) {
            return position;
        }
        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ImageView iv;
            if (convertView instanceof ImageView) {
                iv = (ImageView) convertView;
            } else {
                iv = new ImageView(MainActivity.this);
                iv.setAdjustViewBounds(true);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setBackgroundColor(Color.WHITE);
                iv.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            iv.setTag(position);
            if (nightMode) {
                iv.setColorFilter(NIGHT_FILTER);
            } else {
                iv.clearColorFilter();
            }

            Bitmap cached = pageCache.get(position);
            if (cached != null && !cached.isRecycled()) {
                iv.setImageBitmap(cached);
                return iv;
            }
            iv.setImageBitmap(null);
            iv.setMinimumHeight(dp(420));
            final int pos = position;
            final int width = Math.max(720, Math.min(1280, getResources().getDisplayMetrics().widthPixels));
            executor.execute(() -> {
                Bitmap bmp = renderPageBitmap(pos, width);
                if (bmp != null) {
                    pageCache.put(pos, bmp);
                    mainHandler.post(() -> {
                        Object tag = iv.getTag();
                        if (tag instanceof Integer && ((Integer) tag) == pos) {
                            iv.setImageBitmap(bmp);
                        }
                    });
                }
            });
            return iv;
        }
    }

    private void updateNavUi() {
        pageIndicator.setText((currentPage + 1) + " / " + pageCount);
        seekBar.setProgress(currentPage);
        prevBtn.setAlpha(currentPage > 0 ? 1f : 0.4f);
        nextBtn.setAlpha(currentPage < pageCount - 1 ? 1f : 0.4f);
        if (bookmarkBtn != null) {
            boolean saved = getBookmarks(currentUri).contains(currentPage);
            bookmarkBtn.setText(saved ? "★" : "☆");
            bookmarkBtn.setTextColor(saved ? Color.parseColor("#FACC15") : Color.WHITE);
        }
    }

    // ---- Bookmarks ----

    private Set<Integer> getBookmarks(Uri uri) {
        Set<Integer> out = new HashSet<>();
        if (uri == null) return out;
        String raw = prefs.getString(KEY_BOOKMARK_PREFIX + uri.toString(), "");
        if (raw != null && !raw.isEmpty()) {
            for (String s : raw.split(",")) {
                try {
                    out.add(Integer.parseInt(s.trim()));
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    private void saveBookmarks(Uri uri, Set<Integer> set) {
        if (uri == null) return;
        StringBuilder sb = new StringBuilder();
        for (Integer p : set) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        prefs.edit().putString(KEY_BOOKMARK_PREFIX + uri.toString(), sb.toString()).apply();
    }

    private void toggleBookmarkCurrentPage() {
        if (currentUri == null) return;
        Set<Integer> bm = getBookmarks(currentUri);
        if (bm.contains(currentPage)) {
            bm.remove(currentPage);
            Toast.makeText(this, "تمت إزالة الإشارة المرجعية", Toast.LENGTH_SHORT).show();
        } else {
            bm.add(currentPage);
            Toast.makeText(this, "تم حفظ إشارة مرجعية لصفحة " + (currentPage + 1), Toast.LENGTH_SHORT).show();
        }
        saveBookmarks(currentUri, bm);
        updateNavUi();
    }

    private void showBookmarksDialog() {
        if (currentUri == null) return;
        List<Integer> list = new ArrayList<>(getBookmarks(currentUri));
        Collections.sort(list);
        if (list.isEmpty()) {
            Toast.makeText(this, R.string.no_bookmarks, Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            labels[i] = "★ صفحة " + (list.get(i) + 1);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.bookmarks)
                .setItems(labels, (d, which) -> goToPage(list.get(which)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showJumpToPageDialog() {
        if (pageCount <= 0) return;
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("1 - " + pageCount);
        input.setText(String.valueOf(currentPage + 1));
        input.setSelection(input.getText().length());

        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setPadding(dp(22), dp(10), dp(22), 0);
        wrapper.addView(input);

        new AlertDialog.Builder(this)
                .setTitle(R.string.go_to_page)
                .setMessage(R.string.enter_page_number)
                .setView(wrapper)
                .setPositiveButton(R.string.go, (dialog, which) -> {
                    try {
                        goToPage(Integer.parseInt(input.getText().toString().trim()) - 1);
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- Sharing ----

    private void shareCurrentPdf() {
        if (currentUri == null) return;
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("application/pdf");
        share.putExtra(Intent.EXTRA_STREAM, currentUri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(share, getString(R.string.share)));
        } catch (Exception ignored) {
        }
    }

    private void shareCurrentPageAsImage() {
        if (pdfRenderer == null) return;
        final int idx = currentPage;
        executor.execute(() -> {
            Uri imgUri;
            synchronized (MainActivity.this) {
                imgUri = PdfTools.renderPageToShareUri(this, pdfRenderer, idx);
            }
            mainHandler.post(() -> {
                if (imgUri == null) {
                    Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("image/jpeg");
                share.putExtra(Intent.EXTRA_STREAM, imgUri);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(Intent.createChooser(share, getString(R.string.share_page_image)));
                } catch (Exception ignored) {
                }
            });
        });
    }

    // ---- Recents, Pin, Rename, Search ----

    private String queryDisplayName(Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) name = cursor.getString(idx);
                }
            } catch (Exception ignored) {
            }
        }
        if (name == null) {
            String path = uri.getLastPathSegment();
            if (path != null) {
                int cut = path.lastIndexOf('/');
                name = cut >= 0 ? path.substring(cut + 1) : path;
            }
        }
        return name != null && !name.isEmpty() ? name : "document.pdf";
    }

    private void saveRecent(Uri uri, String name) {
        String uriStr = uri.toString();
        List<String> list = loadListPref(KEY_RECENTS);
        list.remove(uriStr);
        list.add(0, uriStr);
        while (list.size() > MAX_RECENTS) list.remove(list.size() - 1);
        saveListPref(KEY_RECENTS, list);
        if (!prefs.contains(KEY_NAME_PREFIX + uriStr)) {
            prefs.edit().putString(KEY_NAME_PREFIX + uriStr, name).apply();
        }
    }

    private List<String> loadListPref(String key) {
        List<String> result = new ArrayList<>();
        String raw = prefs.getString(key, "");
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                if (!line.trim().isEmpty()) result.add(line.trim());
            }
        }
        return result;
    }

    private void saveListPref(String key, List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i));
        }
        prefs.edit().putString(key, sb.toString()).apply();
    }

    private void clearUnpinnedRecents() {
        Set<String> pinned = new HashSet<>(loadListPref(KEY_PINNED));
        List<String> kept = new ArrayList<>();
        for (String u : loadListPref(KEY_RECENTS)) {
            if (pinned.contains(u)) kept.add(u);
        }
        saveListPref(KEY_RECENTS, kept);
        refreshRecentList();
    }

    private void refreshRecentList() {
        if (recentListContainer == null) return;
        recentListContainer.removeAllViews();
        List<String> all = loadListPref(KEY_RECENTS);
        Set<String> pinnedSet = new HashSet<>(loadListPref(KEY_PINNED));

        // Sort: pinned first, then recent order
        List<String> ordered = new ArrayList<>();
        for (String u : all) if (pinnedSet.contains(u)) ordered.add(u);
        for (String u : all) if (!pinnedSet.contains(u)) ordered.add(u);

        int cardBg = nightMode ? Color.parseColor("#1E293B") : Color.WHITE;
        int nameColor = nightMode ? Color.parseColor("#F1F5F9") : Color.parseColor("#0F172A");
        int metaColor = nightMode ? Color.parseColor("#94A3B8") : Color.parseColor("#64748B");

        int shown = 0;
        for (String uriStr : ordered) {
            String name = prefs.getString(KEY_NAME_PREFIX + uriStr, "document.pdf");
            if (!searchQuery.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(searchQuery)) {
                continue;
            }
            shown++;
            boolean isPinned = pinnedSet.contains(uriStr);
            int savedPage = prefs.getInt(KEY_PAGE_PREFIX + uriStr, 0);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundedRect(cardBg, 12));
            card.setPadding(dp(12), dp(12), dp(8), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(9);

            TextView icon = new TextView(this);
            icon.setText(isPinned ? "📌" : "PDF");
            icon.setTextColor(Color.WHITE);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPinned ? 14 : 10);
            icon.setTypeface(null, Typeface.BOLD);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(roundedRect(Color.parseColor(isPinned ? "#0284C7" : "#DC2626"), 8));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(40), dp(40));
            iconLp.setMarginEnd(dp(12));
            card.addView(icon, iconLp);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);

            TextView nameView = new TextView(this);
            nameView.setText(name);
            nameView.setTextColor(nameColor);
            nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(nameView);

            TextView metaView = new TextView(this);
            metaView.setText((isPinned ? "مثبت • " : "") + "آخر صفحة: " + (savedPage + 1));
            metaView.setTextColor(metaColor);
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            metaView.setPadding(0, dp(2), 0, 0);
            info.addView(metaView);

            card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView menuBtn = new TextView(this);
            menuBtn.setText("⋮");
            menuBtn.setTextColor(metaColor);
            menuBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            menuBtn.setGravity(Gravity.CENTER);
            menuBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
            menuBtn.setOnClickListener(v -> showRecentItemMenu(uriStr, name, isPinned));
            card.addView(menuBtn);

            card.setOnClickListener(v -> openPdfUri(Uri.parse(uriStr), false));
            card.setOnLongClickListener(v -> {
                showRecentItemMenu(uriStr, name, isPinned);
                return true;
            });
            recentListContainer.addView(card, lp);
        }

        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(searchQuery.isEmpty() ? getString(R.string.no_recent) : "لا توجد نتائج مطابقة للبحث");
            empty.setTextColor(metaColor);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(26), dp(16), dp(26));
            empty.setBackground(roundedRect(cardBg, 12));
            recentListContainer.addView(empty);
        }
    }

    private void showRecentItemMenu(final String uriStr, final String currentLabel, final boolean isPinned) {
        String[] opts = {
                isPinned ? "إلغاء التثبيت" : "تثبيت في الأعلى 📌",
                "إعادة تسمية",
                "حذف من القائمة"
        };
        new AlertDialog.Builder(this)
                .setTitle(currentLabel)
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        List<String> pinned = loadListPref(KEY_PINNED);
                        if (isPinned) pinned.remove(uriStr);
                        else if (!pinned.contains(uriStr)) pinned.add(0, uriStr);
                        saveListPref(KEY_PINNED, pinned);
                        refreshRecentList();
                    } else if (which == 1) {
                        showRenameDialog(uriStr, currentLabel);
                    } else {
                        List<String> rec = loadListPref(KEY_RECENTS);
                        rec.remove(uriStr);
                        saveListPref(KEY_RECENTS, rec);
                        List<String> pinned = loadListPref(KEY_PINNED);
                        pinned.remove(uriStr);
                        saveListPref(KEY_PINNED, pinned);
                        refreshRecentList();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showRenameDialog(final String uriStr, String currentLabel) {
        final EditText input = new EditText(this);
        input.setText(currentLabel);
        input.setSelection(input.getText().length());
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(10), dp(20), 0);
        wrap.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("إعادة تسمية (في القائمة)")
                .setView(wrap)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String newName = input.getText().toString().trim();
                    if (!newName.isEmpty()) {
                        prefs.edit().putString(KEY_NAME_PREFIX + uriStr, newName).apply();
                        refreshRecentList();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- Default Reader Prompt & Cleanup ----

    private void maybePromptSetDefault() {
        if (prefs.getBoolean(KEY_DEFAULT_PROMPT_SHOWN, false)) return;
        if (isDefaultPdfReader()) {
            prefs.edit().putBoolean(KEY_DEFAULT_PROMPT_SHOWN, true).apply();
            return;
        }
        prefs.edit().putBoolean(KEY_DEFAULT_PROMPT_SHOWN, true).apply();
        new AlertDialog.Builder(this)
                .setTitle(R.string.default_dialog_title)
                .setMessage(R.string.default_dialog_msg)
                .setPositiveButton(R.string.set_default_now, (dialog, which) -> openDefaultSettings())
                .setNegativeButton(R.string.later, null)
                .show();
    }

    private boolean isDefaultPdfReader() {
        try {
            Intent test = new Intent(Intent.ACTION_VIEW);
            test.setDataAndType(Uri.parse("content://com.litepdf.reader/test.pdf"), "application/pdf");
            ResolveInfo info = getPackageManager().resolveActivity(test, PackageManager.MATCH_DEFAULT_ONLY);
            return info != null && info.activityInfo != null
                    && getPackageName().equals(info.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    private void openDefaultSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(new Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {
        }
    }

    private synchronized void closePdf() {
        if (pageCache != null) pageCache.evictAll();
        if (pdfRenderer != null) {
            try { pdfRenderer.close(); } catch (Exception ignored) {}
            pdfRenderer = null;
        }
        if (fileDescriptor != null) {
            try { fileDescriptor.close(); } catch (Exception ignored) {}
            fileDescriptor = null;
        }
        pageCount = 0;
        currentUri = null;
    }

    @Override
    public void onBackPressed() {
        if (readerContainer.getVisibility() == View.VISIBLE && !Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        closePdf();
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
