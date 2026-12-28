package com.litepdf.reader;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ScanActivity extends Activity {

    public static final String EXTRA_RESULT_PDF_URI = "result_pdf_uri";
    private static final int REQ_CAMERA = 2001;
    private static final int REQ_SAVE_PDF = 2002;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<File> scannedPageFiles = new ArrayList<>();

    private File currentPhotoFile;
    private Bitmap currentBitmap;
    private int selectedFilter = SmartCropDetector.FILTER_ENHANCE;

    private CropView cropView;
    private TextView pageCountBadge;
    private TextView[] filterBtns = new TextView[3];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        launchCamera();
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

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#1E293B"));
        topBar.setPadding(dp(10), dp(10), dp(12), dp(10));

        TextView closeBtn = new TextView(this);
        closeBtn.setText("×");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        closeBtn.setPadding(dp(10), dp(2), dp(12), dp(2));
        closeBtn.setOnClickListener(v -> finish());
        topBar.addView(closeBtn);

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.crop_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(null, Typeface.BOLD);
        titleWrap.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.crop_hint);
        hint.setTextColor(Color.parseColor("#94A3B8"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titleWrap.addView(hint);
        topBar.addView(titleWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        pageCountBadge = new TextView(this);
        pageCountBadge.setTextColor(Color.WHITE);
        pageCountBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pageCountBadge.setTypeface(null, Typeface.BOLD);
        pageCountBadge.setBackground(roundedRect(Color.parseColor("#0284C7"), 10));
        pageCountBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        updateBadge();
        topBar.addView(pageCountBadge);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Interactive Crop View
        cropView = new CropView(this);
        root.addView(cropView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Filter row
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER);
        filterRow.setBackgroundColor(Color.parseColor("#1E293B"));
        filterRow.setPadding(dp(10), dp(8), dp(10), dp(6));

        int[] labels = {R.string.filter_original, R.string.filter_enhance, R.string.filter_bw};
        for (int i = 0; i < 3; i++) {
            final int filter = i;
            TextView b = new TextView(this);
            b.setText(labels[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setTypeface(null, Typeface.BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(12), dp(7), dp(12), dp(7));
            b.setOnClickListener(v -> {
                selectedFilter = filter;
                updateFilterUi();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(4), 0, dp(4), 0);
            filterBtns[i] = b;
            filterRow.addView(b, lp);
        }
        updateFilterUi();
        root.addView(filterRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Action row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setBackgroundColor(Color.parseColor("#1E293B"));
        actions.setPadding(dp(10), dp(6), dp(10), dp(12));

        TextView retakeBtn = makeActionBtn(getString(R.string.retake), "#334155");
        retakeBtn.setOnClickListener(v -> launchCamera());
        actions.addView(retakeBtn, weightedBtnLp());

        TextView autoBtn = makeActionBtn(getString(R.string.auto_crop), "#334155");
        autoBtn.setOnClickListener(v -> {
            if (currentBitmap != null) {
                PointF[] auto = SmartCropDetector.detectDocumentCorners(currentBitmap);
                cropView.setCorners(auto);
            }
        });
        actions.addView(autoBtn, weightedBtnLp());

        TextView addBtn = makeActionBtn(getString(R.string.add_page), "#0284C7");
        addBtn.setOnClickListener(v -> commitCurrentPage(true));
        actions.addView(addBtn, weightedBtnLp());

        TextView saveBtn = makeActionBtn(getString(R.string.save_pdf), "#DC2626");
        saveBtn.setOnClickListener(v -> commitCurrentPage(false));
        actions.addView(saveBtn, weightedBtnLp());

        root.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private LinearLayout.LayoutParams weightedBtnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private TextView makeActionBtn(String text, String colorHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(roundedRect(Color.parseColor(colorHex), 10));
        tv.setPadding(dp(6), dp(11), dp(6), dp(11));
        return tv;
    }

    private void updateFilterUi() {
        for (int i = 0; i < 3; i++) {
            boolean active = (i == selectedFilter);
            filterBtns[i].setBackground(roundedRect(
                    Color.parseColor(active ? "#0284C7" : "#334155"), 8));
            filterBtns[i].setTextColor(active ? Color.WHITE : Color.parseColor("#CBD5E1"));
        }
    }

    private void updateBadge() {
        int total = scannedPageFiles.size() + (currentBitmap != null ? 1 : 0);
        pageCountBadge.setText("ص " + Math.max(1, total));
    }

    private void launchCamera() {
        try {
            File dir = new File(getCacheDir(), "scans");
            if (!dir.exists()) dir.mkdirs();
            currentPhotoFile = new File(dir, "raw_" + System.currentTimeMillis() + ".jpg");
            Uri photoUri = CacheFileProvider.getUriForFile(this, currentPhotoFile);

            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
            cam.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(cam, REQ_CAMERA);
        } catch (Exception e) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_LONG).show();
            if (scannedPageFiles.isEmpty()) {
                finish();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAMERA) {
            if (resultCode == RESULT_OK && currentPhotoFile != null && currentPhotoFile.exists() && currentPhotoFile.length() > 0) {
                loadAndDetect(currentPhotoFile);
            } else if (currentBitmap == null && scannedPageFiles.isEmpty()) {
                finish();
            }
        } else if (requestCode == REQ_SAVE_PDF) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri destUri = data.getData();
                try {
                    final int takeFlags = data.getFlags()
                            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    getContentResolver().takePersistableUriPermission(destUri, takeFlags);
                } catch (Exception ignored) {
                }
                exportPdf(destUri);
            }
        }
    }

    private void loadAndDetect(final File photoFile) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.auto_crop) + "...");
        pd.setCancelable(false);
        pd.show();

        executor.execute(() -> {
            Bitmap decoded = decodeFileWithExif(photoFile, 1800);
            PointF[] detected = decoded != null
                    ? SmartCropDetector.detectDocumentCorners(decoded)
                    : SmartCropDetector.defaultCorners();
            mainHandler.post(() -> {
                try {
                    if (pd.isShowing()) pd.dismiss();
                } catch (Exception ignored) {
                }
                if (decoded == null) {
                    Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show();
                    if (scannedPageFiles.isEmpty()) finish();
                    return;
                }
                if (currentBitmap != null && !currentBitmap.isRecycled()) {
                    currentBitmap.recycle();
                }
                currentBitmap = decoded;
                cropView.setBitmap(currentBitmap);
                cropView.setCorners(detected);
                updateBadge();
            });
        });
    }

    private void commitCurrentPage(final boolean scanAnother) {
        if (currentBitmap == null) {
            if (!scanAnother && !scannedPageFiles.isEmpty()) {
                launchSavePdf();
            }
            return;
        }

        final PointF[] corners = cropView.getCorners();
        final Bitmap source = currentBitmap;
        final int filter = selectedFilter;

        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.converting_pdf));
        pd.setCancelable(false);
        pd.show();

        executor.execute(() -> {
            boolean saved = false;
            try {
                Bitmap warped = SmartCropDetector.warpAndFilter(source, corners, filter);
                File dir = new File(getCacheDir(), "scans");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, "page_" + System.currentTimeMillis() + ".jpg");
                FileOutputStream fos = new FileOutputStream(out);
                warped.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
                fos.close();
                warped.recycle();
                scannedPageFiles.add(out);
                saved = true;
            } catch (Throwable ignored) {
            }

            final boolean ok = saved;
            mainHandler.post(() -> {
                try {
                    if (pd.isShowing()) pd.dismiss();
                } catch (Exception ignored) {
                }
                if (!ok) {
                    Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (currentBitmap != null && !currentBitmap.isRecycled()) {
                    currentBitmap.recycle();
                    currentBitmap = null;
                    cropView.setBitmap(null);
                }
                if (currentPhotoFile != null && currentPhotoFile.exists()) {
                    currentPhotoFile.delete();
                }
                updateBadge();
                if (scanAnother) {
                    launchCamera();
                } else {
                    launchSavePdf();
                }
            });
        });
    }

    private void launchSavePdf() {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, "scan_" + ts + ".pdf");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_SAVE_PDF);
        } catch (Exception e) {
            Toast.makeText(this, R.string.convert_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void exportPdf(final Uri destUri) {
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage(getString(R.string.converting_pdf));
        pd.setCancelable(false);
        pd.show();

        executor.execute(() -> {
            PdfDocument doc = new PdfDocument();
            boolean ok = false;
            try {
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                for (int i = 0; i < scannedPageFiles.size(); i++) {
                    Bitmap bmp = BitmapFactory.decodeFile(scannedPageFiles.get(i).getAbsolutePath());
                    if (bmp == null) continue;
                    int bw = bmp.getWidth();
                    int bh = bmp.getHeight();
                    int pageW = bw > bh ? 842 : 595;
                    int pageH = bw > bh ? 595 : 842;

                    PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pageW, pageH, i + 1).create();
                    PdfDocument.Page page = doc.startPage(info);
                    Canvas canvas = page.getCanvas();
                    canvas.drawColor(Color.WHITE);

                    float margin = 10f;
                    float scale = Math.min((pageW - margin * 2f) / bw, (pageH - margin * 2f) / bh);
                    float drawW = bw * scale;
                    float drawH = bh * scale;
                    float left = (pageW - drawW) * 0.5f;
                    float top = (pageH - drawH) * 0.5f;
                    canvas.drawBitmap(bmp, null, new RectF(left, top, left + drawW, top + drawH), paint);
                    doc.finishPage(page);
                    bmp.recycle();
                }

                OutputStream os = getContentResolver().openOutputStream(destUri);
                if (os != null) {
                    doc.writeTo(os);
                    os.flush();
                    os.close();
                    ok = true;
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    doc.close();
                } catch (Exception ignored) {
                }
            }

            final boolean success = ok;
            mainHandler.post(() -> {
                try {
                    if (pd.isShowing()) pd.dismiss();
                } catch (Exception ignored) {
                }
                if (success) {
                    Toast.makeText(this, R.string.convert_success, Toast.LENGTH_SHORT).show();
                    Intent result = new Intent();
                    result.putExtra(EXTRA_RESULT_PDF_URI, destUri.toString());
                    setResult(RESULT_OK, result);
                    finish();
                } else {
                    Toast.makeText(this, R.string.convert_error, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private Bitmap decodeFileWithExif(File file, int maxSide) {
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) {
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        int sample = 1;
        int longest = Math.max(bounds.outWidth, bounds.outHeight);
        while ((longest / sample) > maxSide) {
            sample *= 2;
        }
        opts.inSampleSize = Math.max(1, sample);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;

        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        if (bmp == null) return null;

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
                Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                if (rotated != bmp) bmp.recycle();
                return rotated;
            } catch (Throwable ignored) {
            }
        }
        return bmp;
    }

    @Override
    protected void onDestroy() {
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        for (File f : scannedPageFiles) {
            try {
                f.delete();
            } catch (Exception ignored) {
            }
        }
        if (currentPhotoFile != null && currentPhotoFile.exists()) {
            try {
                currentPhotoFile.delete();
            } catch (Exception ignored) {
            }
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
