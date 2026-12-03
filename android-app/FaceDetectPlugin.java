package com.ilavty.camstudy;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.provider.OpenableColumns;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.annotation.ActivityCallback;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Base64;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;

import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 얼굴 찾기(ML Kit) + 영상/사진을 기기 갤러리에 저장하는 작은 플러그인 */
@CapacitorPlugin(name = "FaceDetect")
public class FaceDetectPlugin extends Plugin {
    private FaceDetector detector;
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Map<Integer, OutputStream> outs = new HashMap<>();
    private int next = 1;

    @Override
    public void load() {
        FaceDetectorOptions o = new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.06f)
                .build();
        detector = FaceDetection.getClient(o);
    }

    /** images: base64 JPEG 목록 → results: 사진마다 얼굴 상자 목록 (0~1 비율) */
    @PluginMethod
    public void detectBatch(final PluginCall call) {
        final JSArray images = call.getArray("images");
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    JSArray results = new JSArray();
                    for (int i = 0; i < images.length(); i++) {
                        byte[] bytes = Base64.decode(images.getString(i), Base64.DEFAULT);
                        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        JSArray arr = new JSArray();
                        if (bmp != null) {
                            List<Face> faces = Tasks.await(detector.process(InputImage.fromBitmap(bmp, 0)));
                            for (Face f : faces) {
                                Rect r = f.getBoundingBox();
                                JSObject o = new JSObject();
                                o.put("x", r.left / (double) bmp.getWidth());
                                o.put("y", r.top / (double) bmp.getHeight());
                                o.put("w", r.width() / (double) bmp.getWidth());
                                o.put("h", r.height() / (double) bmp.getHeight());
                                arr.put(o);
                            }
                            bmp.recycle();
                        }
                        results.put(arr);
                    }
                    JSObject ret = new JSObject();
                    ret.put("results", results);
                    call.resolve(ret);
                } catch (Exception e) {
                    call.reject(String.valueOf(e.getMessage()));
                }
            }
        });
    }

    @PluginMethod
    public void saveBegin(PluginCall call) {
        try {
            String name = call.getString("name", "file");
            String mime = call.getString("mime", "application/octet-stream");
            if (Build.VERSION.SDK_INT < 29) {
                call.reject("Android 10 이상에서만 저장할 수 있어요");
                return;
            }
            ContentResolver cr = getContext().getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            Uri col;
            if (mime.startsWith("video")) {
                col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/캠스터디");
            } else if (mime.startsWith("image")) {
                col = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/캠스터디");
            } else {
                col = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/캠스터디");
            }
            Uri uri = cr.insert(col, v);
            OutputStream os = cr.openOutputStream(uri);
            int id = next++;
            outs.put(id, os);
            JSObject r = new JSObject();
            r.put("id", id);
            call.resolve(r);
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void saveChunk(PluginCall call) {
        try {
            OutputStream os = outs.get(call.getInt("id"));
            os.write(Base64.decode(call.getString("data"), Base64.DEFAULT));
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void saveEnd(PluginCall call) {
        try {
            OutputStream os = outs.remove(call.getInt("id"));
            if (os != null) os.close();
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    /* 갤러리에서 사진·영상을 골라 앱 임시 폴더로 복사해 둔다 (웹뷰 파일선택이 폰에서 읽기 실패하는 문제 우회) */
    @PluginMethod
    public void pickFiles(PluginCall call) {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(call, i, "pickDone");
    }

    @ActivityCallback
    private void pickDone(PluginCall call, ActivityResult result) {
        if (call == null) return;
        final Intent data = result.getData();
        if (result.getResultCode() != Activity.RESULT_OK || data == null) {
            JSObject o = new JSObject(); o.put("files", new JSArray()); call.resolve(o); return;
        }
        ex.execute(() -> {
            try {
                java.util.List<Uri> uris = new java.util.ArrayList<>();
                ClipData cd = data.getClipData();
                if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) uris.add(cd.getItemAt(k).getUri());
                else if (data.getData() != null) uris.add(data.getData());
                ContentResolver cr = getContext().getContentResolver();
                JSArray arr = new JSArray();
                for (Uri u : uris) {
                    String name = "friend";
                    Cursor c = null;
                    try {
                        c = cr.query(u, null, null, null, null);
                        if (c != null && c.moveToFirst()) { int ix = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (ix >= 0) name = c.getString(ix); }
                    } catch (Exception ignore) { } finally { if (c != null) c.close(); }
                    String type = cr.getType(u);
                    File f = new File(getContext().getCacheDir(), "pick_" + System.nanoTime() + ".bin");
                    long size = 0;
                    try (InputStream in = cr.openInputStream(u); FileOutputStream out = new FileOutputStream(f)) {
                        byte[] buf = new byte[1 << 16]; int n;
                        while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); size += n; }
                    }
                    JSObject o = new JSObject();
                    o.put("path", f.getAbsolutePath()); o.put("name", name); o.put("type", type == null ? "" : type); o.put("size", size);
                    arr.put(o);
                }
                JSObject r = new JSObject(); r.put("files", arr); call.resolve(r);
            } catch (Exception e) {
                call.reject(String.valueOf(e.getMessage()));
            }
        });
    }

    @PluginMethod
    public void readChunk(PluginCall call) {
        try {
            File f = new File(call.getString("path", ""));
            if (!f.getCanonicalPath().startsWith(getContext().getCacheDir().getCanonicalPath())) { call.reject("경로 오류"); return; }
            long off = call.getData().optLong("offset", 0); int len = call.getInt("length", 1 << 20);
            byte[] b = new byte[len];
            int n;
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) { raf.seek(off); n = raf.read(b); }
            if (n < 0) n = 0;
            JSObject o = new JSObject(); o.put("data", Base64.encodeToString(b, 0, n, Base64.NO_WRAP)); o.put("n", n); call.resolve(o);
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    @PluginMethod
    public void deleteFile(PluginCall call) {
        try {
            File f = new File(call.getString("path", ""));
            if (f.getCanonicalPath().startsWith(getContext().getCacheDir().getCanonicalPath())) f.delete();
        } catch (Exception ignore) { }
        call.resolve();
    }
}
