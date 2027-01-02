package com.google.ai.edge.litertlm;

/**
 * The native calls of Google's LiteRT-LM (liblitertlm_jni.so, v0.21.0, Apache-2.0) that TpuServer makes. The library finds
 * them by this class's name and looks the types below up by theirs, so neither may be renamed. Only the declarations are
 * here: Google's own Kotlin half isn't needed, as messages go in and come out as JSON.
 */
public final class LiteRtLmJni {
    private LiteRtLmJni() {
    }

    /** Called on a thread of the library's. */
    public interface JniMessageCallback {
        void onMessage(String message);

        /** message: the end of the turn (why it ended), or null. */
        void onDone(String message);

        void onError(int code, String message);
    }

    public static native long nativeCreateEngine(String model, String backend, String visionBackend, String audioBackend,
            int maxTokens, int maxImages, String cacheDir, boolean benchmark, Boolean speculative, String npuLibraries,
            String visionNpuLibraries, String audioNpuLibraries, int threads, int audioThreads, int visionTokens, int activationType,
            Boolean ynnpack, Integer speculativeMode, Float speculativeLenience, Boolean gpuIrModel, Boolean neonSampling,
            Boolean npuMasking, Boolean npuCacheUpdate, Boolean npuPle);

    public static native long nativeCreateConversation(long engine, SamplerConfig sampler, String messages, String tools,
            String channels, String context, boolean constrained, Boolean filterChannels, String template, String lora,
            String audioLora, boolean prefill, int maxOutput, ThinkingConfig thinking, boolean responseFormat, Boolean speculative,
            Integer speculativeMode, Float speculativeLenience);

    public static native void nativeDeleteConversation(long conversation);

    public static native void nativeSendMessageAsync(long conversation, String message, String context, JniMessageCallback callback,
            Integer visualTokens, RepetitionPenaltyConfig penalty, NoRepeatNgramConfig ngram, int[] suppress, int maxOutput,
            ThinkingConfig thinking, int constraintType, String constraint, int toolChoice, String[] toolNames);

    public static native void nativeConversationCancelProcess(long conversation);

    public static native int nativeConversationGetTokenCount(long conversation);

    public static native void nativeSetMinLogSeverity(int severity);
}
