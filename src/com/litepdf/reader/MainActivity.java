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
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_OPEN_PDF = 1001;
    private static final int REQ_PICK_IMAGES = 1002;
    private static final int REQ_SAVE_PDF = 1003;
    private static final int REQ_SCAN_CAMERA = 1004;
    private static final String PREFS_NAME = "litepdf_prefs";
    private static final String KEY_NIGHT_MODE = "night_mode";
    private static final String KEY_RECENTS = "recent_uris";
    private static final String KEY_PAGE_PREFIX = "page_";
    private static final String KEY_NAME_PREFIX = "name_";
    private static final String KEY_DEFAULT_PROMPT_SHOWN = "default_prompt_shown";
    private static final int MAX_RECENTS = 15;

    private final List<Uri> pendingImageUris = new ArrayList<>();

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private ParcelFileDescriptor fileDescriptor;
    private PdfRenderer pdfRenderer;
    private Uri currentUri;
    private String currentName = "";
    private int currentPage = 0;
    private int pageCount = 0;
    private boolean nightMode = false;
    private boolean controlsVisible = true;
    private Bitmap currentBitmap;

    private FrameLayout rootLayout;
    private View homeContainer;
    private View readerContainer;
    private LinearLayout recentListContainer;
    private TextView appTitleView;
    private TextView recentTitleView;

    private ZoomablePageView pageView;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private TextView titleView;
    private TextView pageIndicator;
    private TextView nightBtn;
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
        layout.setPadding(dp(20), dp(36), dp(20), dp(28));
        scroll.addView(layout, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // App Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setPadding(0, dp(12), 0, dp(24));

        TextView badge = new TextView(this);
        badge.setText("PDF");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedRect(Color.parseColor("#DC2626"), 18));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(70), dp(70));
        badgeLp.bottomMargin = dp(14);
        header.addView(badge, badgeLp);

        appTitleView = new TextView(this);
        appTitleView.setText(R.string.app_name);
        appTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        appTitleView.setTypeface(null, Typeface.BOLD);
        appTitleView.setTextColor(Color.parseColor("#0F172A"));
        header.addView(appTitleView);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.home_subtitle);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setTextColor(Color.parseColor("#64748B"));
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(6), 0, 0);
        header.addView(subtitle);

        layout.addView(header);

        // Open PDF Button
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
        btnLp.bottomMargin = dp(12);
        layout.addView(openBtn, btnLp);

        // Scan & Convert Row
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams toolsRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolsRowLp.bottomMargin = dp(24);

        Button scanBtn = new Button(this);
        scanBtn.setText(R.string.scan_camera);
        scanBtn.setTextColor(Color.WHITE);
        scanBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        scanBtn.setTypeface(null, Typeface.BOLD);
        scanBtn.setAllCaps(false);
        scanBtn.setBackground(roundedRect(Color.parseColor("#0284C7"), 14));
        scanBtn.setPadding(dp(12), dp(13), dp(12), dp(13));
        scanBtn.setOnClickListener(v -> startActivityForResult(
                new Intent(MainActivity.this, ScanActivity.class), REQ_SCAN_CAMERA));
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        scanLp.setMarginEnd(dp(6));
        toolsRow.addView(scanBtn, scanLp);

        Button imgToPdfBtn = new Button(this);
        imgToPdfBtn.setText(R.string.images_to_pdf);
        imgToPdfBtn.setTextColor(Color.WHITE);
        imgToPdfBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        imgToPdfBtn.setTypeface(null, Typeface.BOLD);
        imgToPdfBtn.setAllCaps(false);
        imgToPdfBtn.setBackground(roundedRect(Color.parseColor("#1E293B"), 14));
        imgToPdfBtn.setPadding(dp(12), dp(13), dp(12), dp(13));
        imgToPdfBtn.setOnClickListener(v -> launchImagePicker());
        LinearLayout.LayoutParams imgBtnLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        imgBtnLp.setMarginStart(dp(6));
        toolsRow.addView(imgToPdfBtn, imgBtnLp);

        layout.addView(toolsRow, toolsRowLp);

        // Recent section header
        LinearLayout recentHeader = new LinearLayout(this);
        recentHeader.setOrientation(LinearLayout.HORIZONTAL);
        recentHeader.setGravity(Gravity.CENTER_VERTICAL);
        recentHeader.setPadding(dp(4), 0, dp(4), dp(10));

        recentTitleView = new TextView(this);
        recentTitleView.setText(R.string.recent_files);
        recentTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        recentTitleView.setTypeface(null, Typeface.BOLD);
        recentTitleView.setTextColor(Color.parseColor("#334155"));
        recentHeader.addView(recentTitleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearBtn = new TextView(this);
        clearBtn.setText(R.string.clear_recent);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        clearBtn.setTextColor(Color.parseColor("#DC2626"));
        clearBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        clearBtn.setOnClickListener(v -> {
            prefs.edit().remove(KEY_RECENTS).apply();
            refreshRecentList();
        });
        recentHeader.addView(clearBtn);

        layout.addView(recentHeader);

        // Recent list container
        recentListContainer = new LinearLayout(this);
        recentListContainer.setOrientation(LinearLayout.VERTICAL);
        layout.addView(recentListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void buildReaderView() {
        readerBg = new FrameLayout(this);
        readerContainer = readerBg;

        // PDF Page View
        pageView = new ZoomablePageView(this);
        pageView.setOnPageInteractionListener(new ZoomablePageView.OnPageInteractionListener() {
            @Override
            public void onSingleTap() {
                toggleControls();
            }

            @Override
            public void onSwipeNext() {
                goToPage(currentPage + 1);
            }

            @Override
            public void onSwipePrev() {
                goToPage(currentPage - 1);
            }
        });
        readerBg.addView(pageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#E61E293B"));
        topBar.setPadding(dp(10), dp(10), dp(10), dp(10));

        TextView backBtn = makeToolbarButton("←");
        backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        backBtn.setOnClickListener(v -> showHome());
        topBar.addView(backBtn);

        titleView = new TextView(this);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleView.setPadding(dp(8), 0, dp(8), 0);
        topBar.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        nightBtn = makeToolbarButton(nightMode ? "☀" : "☾");
        nightBtn.setOnClickListener(v -> {
            nightMode = !nightMode;
            prefs.edit().putBoolean(KEY_NIGHT_MODE, nightMode).apply();
            applyThemeColors();
        });
        topBar.addView(nightBtn);

        TextView shareBtn = makeToolbarButton("↗");
        shareBtn.setOnClickListener(v -> shareCurrentPdf());
        topBar.addView(shareBtn);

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
        navRow.addView(pageIndicator, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        return tv;
    }

    private void applyThemeColors() {
        pageView.setNightMode(nightMode);
        nightBtn.setText(nightMode ? "☀" : "☾");
        readerBg.setBackgroundColor(nightMode ? Color.parseColor("#0B0F19") : Color.parseColor("#E2E8F0"));
        homeContainer.setBackgroundColor(nightMode ? Color.parseColor("#0F172A") : Color.parseColor("#F8FAFC"));
        if (appTitleView != null) {
            appTitleView.setTextColor(nightMode ? Color.parseColor("#F8FAFC") : Color.parseColor("#0F172A"));
        }
        if (recentTitleView != null) {
            recentTitleView.setTextColor(nightMode ? Color.parseColor("#CBD5E1") : Color.parseColor("#334155"));
        }
        refreshRecentList();
    }

    private void showHome() {
        closePdf();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        homeContainer.setVisibility(View.VISIBLE);
        readerContainer.setVisibility(View.GONE);
        refreshRecentList();
    }

    private void showReader() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        homeContainer.setVisibility(View.GONE);
        readerContainer.setVisibility(View.VISIBLE);
        controlsVisible = true;
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
    }

    private void toggleControls() {
        controlsVisible = !controlsVisible;
        int vis = controlsVisible ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
    }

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

    private void launchImagePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_IMAGES);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void launchSavePdfPicker(int count) {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        String defaultName = (count == 1 ? "image_" : "images_") + ts + ".pdf";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, defaultName);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_SAVE_PDF);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQ_OPEN_PDF) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    final int takeFlags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                    getContentResolver().takePersistableUriPermission(uri, takeFlags);
                } catch (Exception ignored) {
                }
                openPdfUri(uri, true);
            }
        } else if (requestCode == REQ_PICK_IMAGES) {
            pendingImageUris.clear();
            ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) pendingImageUris.add(u);
                }
            } else if (data.getData() != null) {
                pendingImageUris.add(data.getData());
            }
            if (pendingImageUris.isEmpty()) {
                Toast.makeText(this, R.string.no_images_selected, Toast.LENGTH_SHORT).show();
            } else {
                launchSavePdfPicker(pendingImageUris.size());
            }
        } else if (requestCode == REQ_SAVE_PDF) {
            Uri destUri = data.getData();
            if (destUri != null && !pendingImageUris.isEmpty()) {
                try {
                    final int takeFlags = data.getFlags()
                            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    getContentResolver().takePersistableUriPermission(destUri, takeFlags);
                } catch (Exception ignored) {
                }
                List<Uri> copy = new ArrayList<>(pendingImageUris);
                pendingImageUris.clear();
                convertImagesToPdf(copy, destUri);
            }
        } else if (requestCode == REQ_SCAN_CAMERA) {
            String uriStr = data.getStringExtra(ScanActivity.EXTRA_RESULT_PDF_URI);
            if (uriStr != null && !uriStr.isEmpty()) {
                openPdfUri(Uri.parse(uriStr), true);
            }
        }
    }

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
                    final int currentIdx = i + 1;
                    mainHandler.post(() -> progress.setMessage(
                            getString(R.string.converting_pdf) + " (" + currentIdx + "/" + total + ")"));

                    Bitmap bmp = decodeImageWithExif(imageUris.get(i), 1800);
                    if (bmp == null) continue;

                    int bw = bmp.getWidth();
                    int bh = bmp.getHeight();
                    // A4 size at 72 DPI: 595 x 842 (auto portrait/landscape)
                    int pageW = bw > bh ? 842 : 595;
                    int pageH = bw > bh ? 595 : 842;

                    PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(pageW, pageH, pagesCreated + 1).create();
                    PdfDocument.Page page = document.startPage(pageInfo);
                    Canvas canvas = page.getCanvas();
                    canvas.drawColor(Color.WHITE);

                    float margin = 12f;
                    float availW = pageW - margin * 2f;
                    float availH = pageH - margin * 2f;
                    float scale = Math.min(availW / bw, availH / bh);
                    float drawW = bw * scale;
                    float drawH = bh * scale;
                    float left = (pageW - drawW) * 0.5f;
                    float top = (pageH - drawH) * 0.5f;

                    canvas.drawBitmap(bmp, null, new RectF(left, top, left + drawW, top + drawH), paint);
                    document.finishPage(page);
                    bmp.recycle();
                    pagesCreated++;
                }

                if (pagesCreated > 0) {
                    OutputStream os = null;
                    try {
                        os = getContentResolver().openOutputStream(destUri);
                        if (os != null) {
                            document.writeTo(os);
                            os.flush();
                            success = true;
                        }
                    } finally {
                        if (os != null) {
                            try {
                                os.close();
                            } catch (Exception ignored) {
                            }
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
                    Toast.makeText(MainActivity.this, R.string.convert_success, Toast.LENGTH_SHORT).show();
                    openPdfUri(destUri, true);
                } else {
                    Toast.makeText(MainActivity.this, R.string.convert_error, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private Bitmap decodeImageWithExif(Uri uri, int maxSide) {
        ContentResolver cr = getContentResolver();
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        if (Build.VERSION.SDK_INT >= 24) {
            InputStream exifIn = null;
            try {
                exifIn = cr.openInputStream(uri);
                if (exifIn != null) {
                    ExifInterface exif = new ExifInterface(exifIn);
                    orientation = exif.getAttributeInt(
                            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                }
            } catch (Exception ignored) {
            } finally {
                if (exifIn != null) {
                    try {
                        exifIn.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = null;
        try {
            in = cr.openInputStream(uri);
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxSide);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;

        Bitmap decoded = null;
        InputStream in2 = null;
        try {
            in2 = cr.openInputStream(uri);
            if (in2 == null) return null;
            decoded = BitmapFactory.decodeStream(in2, null, opts);
        } catch (Throwable e) {
            return null;
        } finally {
            if (in2 != null) {
                try {
                    in2.close();
                } catch (Exception ignored) {
                }
            }
        }
        if (decoded == null) return null;

        int degrees = 0;
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                degrees = 90;
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                degrees = 180;
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                degrees = 270;
                break;
        }
        if (degrees != 0) {
            try {
                Matrix m = new Matrix();
                m.postRotate(degrees);
                Bitmap rotated = Bitmap.createBitmap(
                        decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
                if (rotated != decoded) {
                    decoded.recycle();
                }
                return rotated;
            } catch (Throwable ignored) {
                return decoded;
            }
        }
        return decoded;
    }

    private int calculateInSampleSize(int width, int height, int maxSide) {
        int inSampleSize = 1;
        int longest = Math.max(width, height);
        while ((longest / inSampleSize) > maxSide) {
            inSampleSize *= 2;
        }
        return Math.max(1, inSampleSize);
    }

    private void openPdfUri(Uri uri, boolean fromPicker) {
        closePdf();
        try {
            ContentResolver cr = getContentResolver();
            ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r");
            if (pfd == null) {
                throw new IllegalStateException("Null file descriptor");
            }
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
            currentName = queryDisplayName(uri);
            titleView.setText(currentName);

            int savedPage = prefs.getInt(KEY_PAGE_PREFIX + uri.toString(), 0);
            if (savedPage < 0 || savedPage >= pageCount) {
                savedPage = 0;
            }
            currentPage = savedPage;

            saveRecent(uri, currentName);
            seekBar.setMax(Math.max(0, pageCount - 1));
            showReader();
            renderPage(currentPage);
        } catch (Exception e) {
            Toast.makeText(this, R.string.error_open_pdf, Toast.LENGTH_LONG).show();
            if (readerContainer.getVisibility() != View.VISIBLE) {
                showHome();
            }
        }
    }

    private void goToPage(int index) {
        if (pdfRenderer == null || pageCount <= 0) return;
        int target = Math.max(0, Math.min(pageCount - 1, index));
        if (target == currentPage && currentBitmap != null) return;
        currentPage = target;
        if (currentUri != null) {
            prefs.edit().putInt(KEY_PAGE_PREFIX + currentUri.toString(), currentPage).apply();
        }
        renderPage(currentPage);
    }

    private void renderPage(int index) {
        updateNavUi();
        if (pdfRenderer == null) return;

        if (isRendering) {
            pendingPage = index;
            return;
        }
        isRendering = true;

        DisplayMetrics dm = getResources().getDisplayMetrics();
        final int targetWidth = Math.max(1080, Math.min(2200, (int) (dm.widthPixels * 1.5f)));

        executor.execute(() -> {
            Bitmap bmp = null;
            synchronized (MainActivity.this) {
                if (pdfRenderer == null) {
                    isRendering = false;
                    return;
                }
                PdfRenderer.Page page = null;
                try {
                    page = pdfRenderer.openPage(index);
                    int pw = page.getWidth();
                    int ph = page.getHeight();
                    int bw = targetWidth;
                    int bh = Math.max(1, Math.round((float) ph * bw / pw));

                    bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bmp);
                    canvas.drawColor(Color.WHITE);
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                } catch (Throwable ignored) {
                } finally {
                    if (page != null) {
                        try {
                            page.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }

            final Bitmap result = bmp;
            mainHandler.post(() -> {
                if (result != null) {
                    Bitmap old = currentBitmap;
                    currentBitmap = result;
                    pageView.setImageBitmap(result);
                    if (old != null && !old.isRecycled()) {
                        old.recycle();
                    }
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

    private void updateNavUi() {
        pageIndicator.setText((currentPage + 1) + " / " + pageCount);
        seekBar.setProgress(currentPage);
        prevBtn.setAlpha(currentPage > 0 ? 1f : 0.4f);
        nextBtn.setAlpha(currentPage < pageCount - 1 ? 1f : 0.4f);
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
                        int num = Integer.parseInt(input.getText().toString().trim());
                        goToPage(num - 1);
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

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

    private String queryDisplayName(Uri uri) {
        String name = null;
        if ("content".equals(uri.getScheme())) {
            Cursor cursor = null;
            try {
                cursor = getContentResolver().query(uri, null, null, null, null);
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) {
                        name = cursor.getString(idx);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (cursor != null) cursor.close();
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
        List<String> list = loadRecentUris();
        list.remove(uriStr);
        list.add(0, uriStr);
        while (list.size() > MAX_RECENTS) {
            list.remove(list.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(list.get(i));
        }
        prefs.edit()
                .putString(KEY_RECENTS, sb.toString())
                .putString(KEY_NAME_PREFIX + uriStr, name)
                .apply();
    }

    private List<String> loadRecentUris() {
        List<String> result = new ArrayList<>();
        String raw = prefs.getString(KEY_RECENTS, "");
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                if (!line.trim().isEmpty()) {
                    result.add(line.trim());
                }
            }
        }
        return result;
    }

    private void refreshRecentList() {
        if (recentListContainer == null) return;
        recentListContainer.removeAllViews();
        List<String> uris = loadRecentUris();
        int cardBg = nightMode ? Color.parseColor("#1E293B") : Color.WHITE;
        int nameColor = nightMode ? Color.parseColor("#F1F5F9") : Color.parseColor("#0F172A");
        int metaColor = nightMode ? Color.parseColor("#94A3B8") : Color.parseColor("#64748B");

        if (uris.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.no_recent);
            empty.setTextColor(metaColor);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(28), dp(16), dp(28));
            empty.setBackground(roundedRect(cardBg, 12));
            recentListContainer.addView(empty);
            return;
        }

        for (String uriStr : uris) {
            String name = prefs.getString(KEY_NAME_PREFIX + uriStr, "document.pdf");
            int savedPage = prefs.getInt(KEY_PAGE_PREFIX + uriStr, 0);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(roundedRect(cardBg, 12));
            card.setPadding(dp(14), dp(14), dp(14), dp(14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);

            TextView icon = new TextView(this);
            icon.setText("PDF");
            icon.setTextColor(Color.WHITE);
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            icon.setTypeface(null, Typeface.BOLD);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(roundedRect(Color.parseColor("#DC2626"), 8));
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
            metaView.setText("آخر صفحة: " + (savedPage + 1));
            metaView.setTextColor(metaColor);
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            metaView.setPadding(0, dp(2), 0, 0);
            info.addView(metaView);

            card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.setOnClickListener(v -> openPdfUri(Uri.parse(uriStr), false));
            recentListContainer.addView(card, lp);
        }
    }

    private synchronized void closePdf() {
        if (pdfRenderer != null) {
            try {
                pdfRenderer.close();
            } catch (Exception ignored) {
            }
            pdfRenderer = null;
        }
        if (fileDescriptor != null) {
            try {
                fileDescriptor.close();
            } catch (Exception ignored) {
            }
            fileDescriptor = null;
        }
        pageCount = 0;
        currentUri = null;
    }

    private void maybePromptSetDefault() {
        if (prefs.getBoolean(KEY_DEFAULT_PROMPT_SHOWN, false)) {
            return;
        }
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
                .setCancelable(true)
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
        Intent intent;
        if (Build.VERSION.SDK_INT >= 31) {
            intent = new Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception ignored) {
        }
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
