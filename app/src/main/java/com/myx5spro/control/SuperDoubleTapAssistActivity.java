package com.myx5spro.control;

import android.app.Activity;
import android.os.Bundle;

/**
 * 超级双击的 Assist 入口：部分系统（如 HyperOS）的「默认数字助理应用」要求应用提供
 * ACTION_ASSIST 的 Activity 才会出现在候选列表里；系统通过该入口触发时执行同一套动作，
 * 不显示界面，执行后立即结束。
 */
public class SuperDoubleTapAssistActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (SuperDoubleTap.isEnabled(this)) {
            SuperDoubleTap.execute(getApplicationContext(), SuperDoubleTap.getAction(this), null);
        }
        finish();
    }
}
