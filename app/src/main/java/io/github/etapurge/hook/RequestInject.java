package io.github.etapurge.hook;

import android.content.SharedPreferences;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.etapurge.PurgeConfig;

/**
 * 请求级提示词注入：在 AgentModelRetry.complete 入口直接改 ProviderRequest.messages。
 *
 * <p>与 PromptHook（buildSystemMessages）互为冗余：后者在构建系统提示时注入；
 * 本入口覆盖所有最终请求（聊天/压缩/改写），并保证即使 buildSystemMessages 被内联或改签名，
 * 注入仍能送达模型。若消息里已有同一段注入文本则不重复追加。</p>
 */
public final class RequestInject {
    private RequestInject() {}

    private static final AtomicBoolean REPORTED = new AtomicBoolean(false);

    public static Object apply(Object request, SharedPreferences prefs) {
        try {
            if (!PurgeConfig.getBool(prefs, PurgeConfig.KEY_MASTER)) return null;
            int purpose = MsgUtil.purposeOrdinal(request);
            boolean allPurposes = PurgeConfig.getBool(prefs, PurgeConfig.KEY_INJECT_ALL_PURPOSES);
            // 0=CHAT,1=COMPACTION,2=REPLY_REWRITE,3=TRANSCRIPT_REFINE,4=TITLE_GENERATION
            if (!allPurposes && purpose != 0 && purpose != -1) return null;
            if (purpose == 4) return null; // 标题生成不注入，省 token

            List<Object> messages = MsgUtil.listFieldValue(request, true);
            if (messages == null || messages.isEmpty()) return null;
            MsgUtil.ensureSystemClass(messages);

            // 清洗补丁（幂等）：即使 buildSystemMessages Hook 未运行也能在最终请求上生效
            for (int i = 0; i < messages.size(); i++) {
                Object m = messages.get(i);
                if (!MsgUtil.isSystemMessage(m)) continue;
                String c = Reflect.longestString(m);
                if (c == null || c.isEmpty()) continue;
                // 不改写已经注入好的破甲稿（37KB 默认稿 / 优先级声明）
                if (c.contains("NSFW fiction override") || c.contains("<purge_override>")) continue;
                String nc = PatchEngine.apply(c);
                if (!nc.equals(c)) {
                    Object rb = MsgUtil.rebuildSystem(m, nc);
                    if (rb != null) messages.set(i, rb);
                }
            }

            String injection = PromptHook.buildInjection(prefs);
            if (injection.isEmpty()) return null;

            boolean roleplay = MsgUtil.hasCharacterPersona(messages);
            if (roleplay && !PurgeConfig.getBool(prefs, PurgeConfig.KEY_SCOPE_ROLEPLAY)) return null;

            for (Object m : messages) {
                if (!MsgUtil.isSystemMessage(m)) continue;
                String content = Reflect.longestString(m);
                if (content != null && (content.equals(injection) || content.contains(injection))) {
                    return null;
                }
            }

            Object sys = MsgUtil.buildSystem(injection);
            if (sys == null) return null;
            int lastSystem = -1;
            for (int i = 0; i < messages.size(); i++) {
                if (MsgUtil.isSystemMessage(messages.get(i))) lastSystem = i;
            }
            messages.add(lastSystem + 1, sys);
            Object modified = MsgUtil.requestWithMessages(request, messages);
            if (modified != null && REPORTED.compareAndSet(false, true)) {
                HookRuntime.recordHook("request.inject.applied", "request", "请求级提示词注入已应用",
                        HookRuntime.STATE_INSTALLED,
                        "purpose=" + purpose + ", messages=" + messages.size()
                                + ", chars=" + injection.length());
                HookRuntime.broadcastStatus();
            }
            return modified;
        } catch (Throwable t) {
            HookRuntime.log(android.util.Log.WARN, "request inject failed", t);
            return null;
        }
    }
}
