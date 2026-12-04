package com.sakura.airannounce;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

/**
 * 快捷设置磁贴：一键开关播报，并显示当前状态。
 *
 * 注意：磁贴不是保活手段。TileService 只在快捷设置面板展开时被系统绑定，
 * 面板收起后随即解绑，进程不会因此常驻。真正的保活仍然依赖
 * KeepAliveService 前台服务加 root 侧的解冻守护脚本。
 */
public class AnnounceTileService extends TileService {
    private static final String TAG = "AirAnnounce";

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile();
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();

        if (!MainActivity.hasNotificationAccess(this)) {
            // 没有通知使用权时翻开关没有意义，直接把用户送到主界面做授权。
            Log.i(TAG, "Tile clicked without notification access; opening MainActivity.");
            openMainActivity();
            return;
        }

        SharedPreferences preferences =
                getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE);
        boolean enabled = !preferences.getBoolean(MainActivity.KEY_ENABLED, true);
        preferences.edit().putBoolean(MainActivity.KEY_ENABLED, enabled).apply();
        Log.i(TAG, "Tile toggled, announcements enabled=" + enabled);
        NotificationReaderService.recordEvent(enabled ? "磁贴开启播报" : "磁贴关闭播报");

        MainActivity.syncKeepAlive(this);
        updateTile();
    }

    /**
     * 打开主界面。
     *
     * Android 14（API 34）起，`startActivityAndCollapse(Intent)` 对 targetSdk >= 34 的应用
     * 直接抛 `UnsupportedOperationException` —— 本机 targetSdk 就是 34，而未授权时点磁贴正是
     * 唯一会走到这里的路径，等于「撤了通知使用权之后再点一下磁贴，整个进程崩在 TileService 里」。
     * 34 起改用 PendingIntent 重载；低版本继续用 Intent 重载，minSdk 26 覆盖得到。
     */
    @SuppressWarnings("deprecation")
    private void openMainActivity() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PendingIntent pending = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pending);
            return;
        }
        startActivityAndCollapse(intent);
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) {
            return;
        }

        boolean enabled = getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getBoolean(MainActivity.KEY_ENABLED, true);

        if (!MainActivity.hasNotificationAccess(this)) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            applySubtitle(tile, getString(R.string.tile_state_no_access));
        } else if (enabled) {
            tile.setState(Tile.STATE_ACTIVE);
            applySubtitle(tile, getString(MainActivity.hasBluetoothAudioOutput(this)
                    ? R.string.tile_state_connected
                    : R.string.tile_state_waiting));
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            applySubtitle(tile, getString(R.string.tile_state_disabled));
        }

        tile.setLabel(getString(R.string.tile_label));
        tile.updateTile();
    }

    /** Tile.setSubtitle 从 Android 10 才有，低版本忽略即可。 */
    private void applySubtitle(Tile tile, String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(text);
        }
    }
}
