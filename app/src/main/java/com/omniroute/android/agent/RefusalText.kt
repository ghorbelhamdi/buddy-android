package com.omniroute.android.agent

import java.util.Locale

/**
 * The two sentences a chat says when a request is bigger than the model can take.
 *
 * They live here rather than in a string resource for one reason: the Arabic translations of this app are not in the tree
 * this round was written against - `res/values-ar/` is an empty directory and `values/strings.xml` is the only strings
 * file there is - so adding two entries to a file that does not exist would be a patch that cannot apply. When the
 * translations are back, these two lines move into `values/strings.xml` and `values-ar/strings.xml` unchanged.
 *
 * Both sentences do the same four things, in this order: name the window, name what the chat or the message has reached,
 * say what it means, and offer the way out. Neither promises anything the app does not do, and neither mentions a
 * percentage: a percentage of an estimate is a number pretending to be a fact.
 */
object RefusalText {

    /** The chat has outgrown the window. The window comes first: it is the number the person can act on. */
    @JvmStatic
    fun chatTooLong(window: Int, chat: Int): String = if (arabic()) {
        "نافذة الموديل ${n(window)} توكن، والمحادثة وصلت ${n(chat)}. افتح محادثة جديدة وأنقل لك الخلاصة، " +
            "أو اختر موديلًا بنافذة أكبر."
    } else {
        "The model's window is ${n(window)} tokens and this chat has reached ${n(chat)}. Start a new chat and the " +
            "summary carries over, or pick a model with a bigger window."
    }

    /**
     * One message is bigger than the window on its own.
     *
     * A separate sentence because the answer is different: there is no summary that helps when the thing that does not
     * fit is the thing being sent, and nothing of it is cut - half a pasted file is worse than a refusal, since nobody
     * can tell which half the model read.
     */
    @JvmStatic
    fun messageTooBig(size: Int, window: Int): String = if (arabic()) {
        "الرسالة نفسها أكبر من نافذة هذا الموديل (${n(size)} توكن، والنافذة ${n(window)}). " +
            "اختر موديلًا بنافذة أكبر، أو أرسل جزءًا منها."
    } else {
        "This message alone is bigger than the model's window (${n(size)} tokens against ${n(window)}). Pick a model " +
            "with a bigger window, or send part of it."
    }

    /** Numbers a person reads: 210,000 rather than 210000, in the digits of their own language. */
    private fun n(value: Int): String = String.format(Locale.getDefault(), "%,d", value)

    private fun arabic(): Boolean = Locale.getDefault().language == "ar"
}
