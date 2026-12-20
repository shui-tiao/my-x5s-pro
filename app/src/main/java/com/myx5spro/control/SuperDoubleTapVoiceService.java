package com.myx5spro.control;

import android.service.voice.VoiceInteractionService;

/**
 * 超级双击的语音助手声明入口。
 *
 * <p>只有在用户打开「超级双击」总开关后才启用该组件，系统默认语音助手列表里才会出现本应用；
 * 关闭开关后组件被禁用，相应地从候选列表消失。这里不需要主动做事，触发时由系统绑定
 * {@link SuperDoubleTapSessionService}。
 */
public class SuperDoubleTapVoiceService extends VoiceInteractionService {
}
