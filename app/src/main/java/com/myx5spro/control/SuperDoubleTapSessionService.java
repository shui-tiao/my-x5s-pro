package com.myx5spro.control;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** 系统把语音助手触发交给本应用时创建会话。 */
public class SuperDoubleTapSessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new SuperDoubleTapSession(this);
    }
}
