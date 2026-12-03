package com.ilavty.camstudy;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import android.view.WindowManager;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(FaceDetectPlugin.class);
        super.onCreate(savedInstanceState);
        // 공부하는 동안 화면이 꺼지지 않게, 상태바·내비게이션바는 숨기기 (가장자리를 쓸면 잠깐 나타남)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat c = new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        c.hide(WindowInsetsCompat.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        // 친구 사진·움짤을 갤러리에서 읽을 수 있게 사진 접근 권한을 물어본다
        String[] need = Build.VERSION.SDK_INT >= 33
            ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO}
            : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        boolean ok = true;
        for (String perm : need) if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) ok = false;
        if (!ok) ActivityCompat.requestPermissions(this, need, 7);
    }
}
