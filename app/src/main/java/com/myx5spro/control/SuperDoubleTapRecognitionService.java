package com.myx5spro.control;

import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/**
 * 超级双击配套的语音识别服务占位实现。
 *
 * <p>系统的 VoiceInteractionServiceInfo 会校验语音交互服务是否同时声明了 sessionService 与
 * recognitionService，缺少 recognitionService 时整项声明会被判为无效（表现为在「默认数字助理应用」
 * 选中后立刻被系统重置为「无」）。超级双击不做语音识别，这里直接返回无匹配，不占用麦克风。
 */
public class SuperDoubleTapRecognitionService extends RecognitionService {
    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        try {
            listener.error(SpeechRecognizer.ERROR_NO_MATCH);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onStopListening(Callback listener) {
    }

    @Override
    protected void onCancel(Callback listener) {
    }
}
