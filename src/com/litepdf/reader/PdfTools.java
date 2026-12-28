package com.litepdf.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class PdfTools {

    /**
     * Parses a page range string like "1,3,5-8" into 0-based page indices.
     */
    public static Set<Integer> parsePageRange(String input, int pageCount) {
        Set<Integer> result = new HashSet<>();
        if (input == null || input.trim().isEmpty() || pageCount <= 0) {
            return result;
        }
        String[] parts = input.split("[,،;\\s]+");
        for (String part : parts) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            try {
                if (p.contains("-")) {
                    String[] bounds = p.split("-");
                    if (bounds.length == 2) {
                        int a = Integer.parseInt(bounds[0].trim());
                        int b = Integer.parseInt(bounds[1].trim());
                        int start = Math.max(1, Math.min(a, b));
                        int end = Math.min(pageCount, Math.max(a, b));
                        for (int i = start; i <= end; i++) {
                            result.add(i - 1);
                        }
                    }
                } else {
                    int num = Integer.parseInt(p);
                    if (num >= 1 && num <= pageCount) {
                        result.add(num - 1);
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

    /**
     * Merges multiple PDF URIs into a single output PDF URI.
     */
    public static boolean mergePdfs(Context ctx, List<Uri> sources, Uri destUri) {
        ContentResolver cr = ctx.getContentResolver();
        PdfDocument outDoc = new PdfDocument();
        int outPageNum = 0;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        try {
            for (Uri src : sources) {
                ParcelFileDescriptor pfd = cr.openFileDescriptor(src, "r");
                if (pfd == null) continue;
                PdfRenderer renderer = null;
                try {
                    renderer = new PdfRenderer(pfd);
                    int count = renderer.getPageCount();
                    for (int i = 0; i < count; i++) {
                        PdfRenderer.Page srcPage = renderer.openPage(i);
                        int pw = srcPage.getWidth();
                        int ph = srcPage.getHeight();
                        int rw = Math.min(1800, Math.max(800, pw * 2));
                        int rh = Math.max(1, Math.round((float) ph * rw / pw));

                        Bitmap bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                        Canvas bc = new Canvas(bmp);
                        bc.drawColor(Color.WHITE);
                        srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                        srcPage.close();

                        outPageNum++;
                        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, outPageNum).create();
                        PdfDocument.Page outPage = outDoc.startPage(info);
                        outPage.getCanvas().drawBitmap(bmp, null, new RectF(0, 0, pw, ph), paint);
                        outDoc.finishPage(outPage);
                        bmp.recycle();
                    }
                } finally {
                    if (renderer != null) {
                        try {
                            renderer.close();
                        } catch (Exception ignored) {
                        }
                    }
                    try {
                        pfd.close();
                    } catch (Exception ignored) {
                    }
                }
            }

            if (outPageNum == 0) return false;
            try (OutputStream os = cr.openOutputStream(destUri)) {
                if (os == null) return false;
                outDoc.writeTo(os);
                os.flush();
                return true;
            }
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                outDoc.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Extracts or deletes specified pages from a PDF URI into destUri.
     */
    public static boolean extractOrDeletePages(Context ctx, Uri srcUri, Uri destUri, Set<Integer> targetPages, boolean deleteMode) {
        ContentResolver cr = ctx.getContentResolver();
        PdfDocument outDoc = new PdfDocument();
        int outPageNum = 0;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        ParcelFileDescriptor pfd = null;
        PdfRenderer renderer = null;
        try {
            pfd = cr.openFileDescriptor(srcUri, "r");
            if (pfd == null) return false;
            renderer = new PdfRenderer(pfd);
            int count = renderer.getPageCount();

            for (int i = 0; i < count; i++) {
                boolean inSet = targetPages.contains(i);
                if (deleteMode ? inSet : !inSet) {
                    continue;
                }
                PdfRenderer.Page srcPage = renderer.openPage(i);
                int pw = srcPage.getWidth();
                int ph = srcPage.getHeight();
                int rw = Math.min(1800, Math.max(800, pw * 2));
                int rh = Math.max(1, Math.round((float) ph * rw / pw));

                Bitmap bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                Canvas bc = new Canvas(bmp);
                bc.drawColor(Color.WHITE);
                srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                srcPage.close();

                outPageNum++;
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, outPageNum).create();
                PdfDocument.Page outPage = outDoc.startPage(info);
                outPage.getCanvas().drawBitmap(bmp, null, new RectF(0, 0, pw, ph), paint);
                outDoc.finishPage(outPage);
                bmp.recycle();
            }

            if (outPageNum == 0) return false;
            try (OutputStream os = cr.openOutputStream(destUri)) {
                if (os == null) return false;
                outDoc.writeTo(os);
                os.flush();
                return true;
            }
        } catch (Throwable t) {
            return false;
        } finally {
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Exception ignored) {
                }
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
            try {
                outDoc.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Stamps a signature bitmap onto targetPageIndex of srcUri and writes the signed PDF to destUri.
     * position: 0 = bottom-right, 1 = bottom-center, 2 = bottom-left.
     */
    public static boolean applySignature(Context ctx, Uri srcUri, Uri destUri, int targetPageIndex, Bitmap sigBmp, int position) {
        ContentResolver cr = ctx.getContentResolver();
        PdfDocument outDoc = new PdfDocument();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        ParcelFileDescriptor pfd = null;
        PdfRenderer renderer = null;
        try {
            pfd = cr.openFileDescriptor(srcUri, "r");
            if (pfd == null) return false;
            renderer = new PdfRenderer(pfd);
            int count = renderer.getPageCount();

            for (int i = 0; i < count; i++) {
                PdfRenderer.Page srcPage = renderer.openPage(i);
                int pw = srcPage.getWidth();
                int ph = srcPage.getHeight();
                int rw = Math.min(1800, Math.max(800, pw * 2));
                int rh = Math.max(1, Math.round((float) ph * rw / pw));

                Bitmap bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
                Canvas bc = new Canvas(bmp);
                bc.drawColor(Color.WHITE);
                srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                srcPage.close();

                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create();
                PdfDocument.Page outPage = outDoc.startPage(info);
                Canvas oc = outPage.getCanvas();
                oc.drawBitmap(bmp, null, new RectF(0, 0, pw, ph), paint);
                bmp.recycle();

                if (i == targetPageIndex && sigBmp != null) {
                    float sigW = pw * 0.30f;
                    float sigH = sigW * ((float) sigBmp.getHeight() / Math.max(1, sigBmp.getWidth()));
                    float margin = pw * 0.06f;
                    float left;
                    if (position == 0) {
                        left = pw - sigW - margin;
                    } else if (position == 1) {
                        left = (pw - sigW) * 0.5f;
                    } else {
                        left = margin;
                    }
                    float top = ph - sigH - ph * 0.06f;
                    oc.drawBitmap(sigBmp, null, new RectF(left, top, left + sigW, top + sigH), paint);
                }

                outDoc.finishPage(outPage);
            }

            try (OutputStream os = cr.openOutputStream(destUri)) {
                if (os == null) return false;
                outDoc.writeTo(os);
                os.flush();
                return true;
            }
        } catch (Throwable t) {
            return false;
        } finally {
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Exception ignored) {
                }
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
            try {
                outDoc.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Renders a single page to a JPEG in the cache scans dir and returns a shareable content URI.
     */
    public static Uri renderPageToShareUri(Context ctx, PdfRenderer renderer, int pageIndex) {
        if (renderer == null) return null;
        PdfRenderer.Page page = null;
        Bitmap bmp = null;
        try {
            page = renderer.openPage(pageIndex);
            int pw = page.getWidth();
            int ph = page.getHeight();
            int rw = Math.min(1800, Math.max(1080, pw * 2));
            int rh = Math.max(1, Math.round((float) ph * rw / pw));

            bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            c.drawColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

            File dir = new File(ctx.getCacheDir(), "scans");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "share_page_" + (pageIndex + 1) + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, fos);
                fos.flush();
            }
            return CacheFileProvider.getUriForFile(ctx, out);
        } catch (Throwable t) {
            return null;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
            if (page != null) {
                try {
                    page.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
