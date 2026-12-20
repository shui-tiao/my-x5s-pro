package com.myx5spro.control;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.voice.VoiceInteractionSession;
import android.util.Log;

/**
 * 超级双击会话：耳机双击触发语音助手 → 系统唤起本会话 → 执行用户选定的动作后立即结束，
 * 不显示任何界面。
 */
public class SuperDoubleTapSession extends VoiceInteractionSession {
    private static final String TAG = "SuperDoubleTap";
    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean handled;

    public SuperDoubleTapSession(Context context) {
        super(context);
        this.context = context;
    }

    @Override
    public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        if (handled) {
            return;
        }
        handled = true;
        if (!SuperDoubleTap.isEnabled(context)) {
            finish();
            return;
        }
        SuperDoubleTap.markTriggered(context);
        String action = SuperDoubleTap.getActionForCurrentState(context);
        Log.i(TAG, "onShow, action=" + action);
        final boolean[] finished = {false};
        Runnable finishOnce = () -> {
            if (finished[0]) {
                return;
            }
            finished[0] = true;
            try {
                finish();
            } catch (Exception ignored) {
            }
        };
        // 兜底：任何异常路径下会话最多停留 10 秒，避免系统认为助手界面一直开着
        handler.postDelayed(finishOnce, 10000L);
        SuperDoubleTap.execute(context.getApplicationContext(), action, finishOnce);
    }
}
