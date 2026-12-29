package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.os.Build;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

/** The floating Buddy bubble and its mini chat panel, drawn as an accessibility overlay. */
final class Bubble extends Cards implements ChatHub.Listener {
    private final BuddyService svc;
    private final WindowManager wm;
    private final Vibrator vibrator;

    private FrameLayout root;
    private WindowManager.LayoutParams lp;

    // collapsed
    private LinearLayout collapsed;
    private ImageView face;
    private TextView badge, pill;
    private ValueAnimator breathing;
    private RingView ring;
    private boolean noteListening;
    // expanded
    private LinearLayout panel, messages, confirmCard;
    private ScrollView scroll;
    /** The messages' scroll view with its "to the end" arrow over it (Ui.withJumpToEnd): what the panel shows or hides. */
    private View scrollFrame;
    /** The card's scrolling part (text and answers), and the most it may take so the panel fits (see buildPanel). */
    private ScrollView cardScroll;
    private int cardRoom = Integer.MAX_VALUE;
    private TextView header, confirmText, confirmLabel;
    private LinearLayout confirmOptions;
    private CountdownRow countdownRow;
    /** A card's countdown (a notification rule's): when it ends and how long it is (elapsedRealtime ms), or 0. */
    private long countdownEnd, countdownLength;
    private Button confirmDeny, confirmChange, confirmChangeIn, confirmApprove, confirmOwn;
    /** The header's Open in the app and Close, and the chat heads' buttons below the panel (see placePanel). */
    private android.widget.ImageButton expandIcon, closeIcon, speakerIcon;
    private View headButtons;
    /** The card asks a question (the ask tool) rather than for approval; askOptions are its buttons. */
    private boolean asking;
    private java.util.List<String> askOptions;
    private EditText input;

    private boolean expanded, running, passThrough, showingList;
    private int imeTop;
    private ConfirmCallback pendingConfirm;
    /** Cards waiting behind the shown one, oldest first: each is answered on its own, none is denied unseen. */
    private final java.util.ArrayDeque<Card> queued = new java.util.ArrayDeque<>();
    /** The shown card's label, before "1 of 3". */
    private String cardLabel = "";
    /** The card shown now (null: none). */
    private Card shownCard;
    private ChatHub hub;
    private Sessions sessions;
    private Sessions.Session viewingSes;
    private ScrollView listScroll;
    private LinearLayout sessionList;

    private ClipboardManager.OnPrimaryClipChangedListener clipboardListener;
    private CodexLive.Ui liveListener;
    private final Context windowContext;
    private final int displayId;

    Bubble(BuddyService svc) {
        this(svc, svc, android.view.Display.DEFAULT_DISPLAY);
    }

    Bubble(BuddyService svc, Context windowContext, int displayId) {
        this.svc = svc;
        this.windowContext = windowContext;
        this.displayId = displayId;
        this.wm = windowContext.getSystemService(WindowManager.class);
        this.vibrator = svc.getSystemService(Vibrator.class);
        this.turns = new Turns(windowContext, new TurnsHost());
    }

    boolean canRehost() {
        return pendingConfirm == null && queued.isEmpty() && !controlling
                && !CodexLive.on() && !drafts.hasParked() && !expanded
                && (input == null || input.length() == 0) && (quoting == null || TextUtils.isEmpty(quoting.get()))
                && (manualMic == null || !manualMic.active()) && !Voice.listening()
                && hub != null && hub.runningCount() == 0;
    }

    private void startOnHost(android.content.Intent intent) {
        if (displayId == android.view.Display.DEFAULT_DISPLAY) {
            svc.startActivity(intent);
            return;
        }
        android.app.ActivityManager am = svc.getSystemService(android.app.ActivityManager.class);
        if (ExternalScreen.blocked(svc, displayId) == null && am != null
                && am.isActivityStartAllowedOnDisplay(svc, displayId, intent)) {
            try {
                svc.startActivity(intent, android.app.ActivityOptions.makeBasic()
                        .setLaunchDisplayId(displayId).toBundle());
                return;
            } catch (RuntimeException ignored) { }
        }
        toast("Could not open this window on the external display.");
    }

    // ------------------------------------------------------------- layout

    void show() {
        root = new FrameLayout(windowContext) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                if (expanded && (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
                    if (e.getAction() == KeyEvent.ACTION_UP) onBack();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                menuTouch(e, false);
                boolean handled = super.dispatchTouchEvent(e);
                menuTouch(e, true);
                return handled;
            }
        };
        buildCollapsed();
        buildPanel();
        followKeyboard();
        root.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE && expanded && pendingConfirm == null) {
                // An edge swipe for Back also lands outside the panel; wait briefly so Back can cancel this.
                root.removeCallbacks(outsideCollapse);
                root.postDelayed(outsideCollapse, 350);
            }
            return false;
        });
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
        root.addView(collapsed);
        applyCollapsedParams();
        createArcs();
        createDismissTarget();
        wm.addView(root, lp);
        createThumb();
        hub = ChatHub.get(svc);
        radial = new RadialMenu(windowContext, wm);
        sessions = hub.sessions;
        hub.addListener(this);
        renderCurrent();
        applyEnabled();
    }

    void remove() {
        if (clipboardListener != null) {
            svc.getSystemService(ClipboardManager.class).removePrimaryClipChangedListener(clipboardListener);
            clipboardListener = null;
        }
        if (liveListener != null) {
            CodexLive.removeUi(liveListener);
            liveListener = null;
        }
        if (radial != null && radial.isOpen()) radial.close(false);
        if (arcs != null) {
            try {
                wm.removeView(arcs);
            } catch (Exception ignored) {
            }
        }
        if (dismissWindow != null) {
            try {
                wm.removeView(dismissWindow);
            } catch (Exception ignored) {
            }
        }
        if (hub != null) hub.removeListener(this);
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        thumbWatching = null;
        backgroundPoll = null;
        if (thumbWindow != null) {
            try {
                wm.removeView(thumbWindow);
            } catch (Exception ignored) {
            }
        }
        if (breathing != null) breathing.cancel();
        root.removeCallbacks(stripTick); // (one queued would paint the panel once more)
        stopTalk(); // (the waves have a window of their own)
        if (manualMic != null) manualMic.close(); // may be partially initialized after a window add fails
        try {
            wm.removeView(root);
        } catch (Exception ignored) {
        }
    }

    private void buildCollapsed() {
        collapsed = new LinearLayout(windowContext);
        collapsed.setOrientation(LinearLayout.HORIZONTAL);
        collapsed.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout bubbleFrame = new FrameLayout(windowContext);
        face = new ImageView(windowContext);
        face.setScaleType(ImageView.ScaleType.FIT_CENTER);
        face.setBackground(null);
        face.setElevation(dp(5));
        showFace(R.drawable.bubble_face);
        face.setContentDescription("Buddy");
        // room around the face for the working ring
        bubbleFrame.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        bubbleFrame.setClipToPadding(false);
        bubbleFrame.setClipChildren(false);
        FrameLayout faceBox = new FrameLayout(windowContext);
        faceBox.setClipChildren(false);
        ring = new RingView(windowContext);
        ring.setVisibility(View.GONE);
        faceBox.addView(ring, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        faceBox.addView(face, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        holdRing = new HoldRing(windowContext);
        faceBox.addView(holdRing, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        // 4. screen readers: "double-tap and hold for actions"
        face.setContentDescription(svc.getString(R.string.bubble_face_description));
        face.setLongClickable(true);
        face.setOnLongClickListener(v -> { // TalkBack's double-tap-and-hold (touches go to DragListener)
            openMenu();
            return true;
        });
        face.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, svc.getString(R.string.bubble_show_actions)));
            }
        });
        LinearLayout column = new LinearLayout(windowContext);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);
        column.addView(faceBox, new LinearLayout.LayoutParams(dp(74), dp(74)));
        // Stop, Add instruction, Stop voice… are in the hold menu (RadialMenu), not chips under the bubble
        bubbleFrame.addView(column);

        badge = new TextView(windowContext);
        badge.setBackground(circle(0xFF34C17B, 0xFFFFF8F1, 2));
        badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP | Gravity.END);
        bubbleFrame.addView(badge, blp);
        collapsed.addView(bubbleFrame);

        pill = new TextView(windowContext);
        pill.setTextColor(Ui.TEXT);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pill.setTypeface(Ui.sans(windowContext, 500));
        pill.setMaxWidth(dp(250));
        pill.setMaxLines(2); // status lines are often longer than one line
        pill.setLineSpacing(0, 1.05f);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        pill.setBackground(rounded(Ui.BG, 18, Ui.ACCENT, 1));
        pill.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP;
        plp.topMargin = dp(22); // level with the face's centre, not the stop button below it
        plp.setMarginStart(dp(6));
        plp.setMarginEnd(dp(6));
        collapsed.addView(pill, plp);
        // the browser's thumbnail, in its own window under the pill (see updateThumb), follows the pill's size
        pill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) updateThumb();
        });
        pill.setOnClickListener(v -> { // paused, the pill is the Resume button
            if (svc.paused() && pendingConfirm == null) svc.resume();
            else {
                selectStatusChat();
                expand();
            }
        });

        face.setOnTouchListener(new DragListener());
    }

    private void buildPanel() {
        panel = new LinearLayout(windowContext) {
            @Override
            protected void onMeasure(int w, int h) {
                cardRoom = Integer.MAX_VALUE;
                giving = 0;
                if (stateRoom != Integer.MAX_VALUE) { // (all of it again, if there is room now)
                    stateRoom = Integer.MAX_VALUE;
                    stateScroll.forceLayout();
                }
                super.onMeasure(w, h);
                boolean card = confirmCard != null && confirmCard.getVisibility() == VISIBLE;
                if (card && MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) {
                    boolean tight = MeasureSpec.getSize(h) < others() + cardNeeds();
                    boolean drawn = tightCard(tight, getMeasuredWidth() >= dp(480));
                    if (tight) giving = 1;
                    if (tight || drawn) super.onMeasure(w, h);
                }
                // the chat's state over the message box, or a card, taller than the room left (landscape, or with the
                // keyboard up) would push the composer out of the panel: their scrolling parts give up the difference
                // instead, the state's first
                int over = over();
                if (over > 0 && giving == 0 && stateScroll != null && stateScroll.getVisibility() == VISIBLE) {
                    stateRoom = Math.max(dp(48), stateScroll.getMeasuredHeight() - over);
                    stateScroll.forceLayout();
                    super.onMeasure(w, h);
                    over = over();
                }
                if (!card) return;
                while (over > 0) {
                    cardAgain(Math.max(dp(48), cardScroll.getMeasuredHeight() - over), w, h);
                    if (over() <= 0 || !giveMore()) return;
                    cardAgain(Integer.MAX_VALUE, w, h); // (its text can have more room again)
                    over = over();
                }
            }

            private void cardAgain(int room, int w, int h) {
                cardRoom = room;
                confirmCard.forceLayout();
                cardScroll.forceLayout();
                super.onMeasure(w, h);
            }

            @Override
            protected void measureChildWithMargins(View v, int w, int usedW, int h, int usedH) {
                if (gives(v)) {
                    int none = MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY);
                    v.measure(none, none);
                } else if (v == confirmCard || v == composer) { // (as high as they need to be: over() tells what is too much)
                    super.measureChildWithMargins(v, w, usedW, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0);
                } else super.measureChildWithMargins(v, w, usedW, h, usedH);
            }

            /** What the panel's parts take beside the card and the messages, as measured. */
            private int others() {
                int sum = getPaddingTop() + getPaddingBottom();
                for (int i = 0; i < getChildCount(); i++) {
                    View v = getChildAt(i);
                    LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
                    if (v == confirmCard || v.getVisibility() == GONE || p.weight > 0) continue;
                    sum += v.getMeasuredHeight() + p.topMargin + p.bottomMargin;
                }
                return sum;
            }

            /** How much taller than the panel its parts are, as measured. */
            private int over() {
                int over = getPaddingTop() + getPaddingBottom() - getMeasuredHeight();
                for (int i = 0; i < getChildCount(); i++) {
                    View v = getChildAt(i);
                    if (v.getVisibility() == GONE) continue;
                    LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
                    over += v.getMeasuredHeight() + p.topMargin + p.bottomMargin;
                }
                return over;
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPaddingRelative(dp(12), dp(10), dp(12), dp(12));
        panel.setBackground(rounded(Ui.BG, 24, Ui.OUTLINE, 1));
        panel.setElevation(dp(10));

        // header like the chat screen: the chat's title (tap: all chats) and agent · model, then plain icons
        LinearLayout top = new LinearLayout(windowContext);
        headRow = top;
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(windowContext);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        titles.setOnClickListener(v -> toggleSessionList());
        header = new TextView(windowContext);
        header.setText("Buddy");
        header.setTextColor(Ui.TEXT);
        header.setTypeface(Ui.sans(windowContext, 600));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.setSingleLine(true);
        header.setEllipsize(TextUtils.TruncateAt.END);
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ms_expand_more, 0);
        header.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
        header.setCompoundDrawablePadding(dp(2));
        titles.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // agent · model · effort, as a chip like the chat screen's: tap to change the model or effort. Under the title,
        // the Linux tools chip, on or off, as there
        LinearLayout chips = new LinearLayout(windowContext);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout chip = Ui.chip(windowContext, "");
        subtitle = (TextView) chip.getChildAt(0);
        chip.setOnClickListener(v -> showModelPicker());
        modelChip = chip; // (it sits in the message box, by the buttons, as on the chat screen)
        LinearLayout tag = Ui.linuxChip(windowContext);
        // a tap turns them off at once, as there; turning them on is the chat screen's sheet, which says what that allows
        tag.setOnClickListener(v -> {
            Sessions.Session ses = sessions.current;
            if (ses.dev) hub.setDev(ses, false);
            else openChatSheet("linux");
        });
        tag.setVisibility(View.GONE);
        linuxTag = tag;
        LinearLayout.LayoutParams ltp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chips.addView(tag, ltp);
        // background mode at a glance, as on the chat screen: green connected, red not; a tap connects or opens its sheet
        LinearLayout bg = new LinearLayout(windowContext);
        bg.setGravity(Gravity.CENTER_VERTICAL);
        bg.setPaddingRelative(dp(7), dp(3), dp(7), dp(3));
        bg.addView(Ui.dot(windowContext, Ui.MUTED, 7));
        LinearLayout.LayoutParams bip = new LinearLayout.LayoutParams(dp(14), dp(14));
        bip.setMarginStart(dp(4));
        bg.addView(Ui.icon(windowContext, R.drawable.ms_layers, Ui.MUTED, 14), bip);
        bg.setOnClickListener(v -> backgroundChipTapped());
        bg.setVisibility(View.GONE);
        bgChip = bg;
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bcp.setMarginStart(dp(6));
        chips.addView(bg, bcp);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chp.topMargin = dp(3);
        titles.addView(chips, chp);
        top.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        // reading replies aloud, on or off, as the chat screen's speaker button; off also stops what is being read
        // (issue #97)
        speakerIcon = toolIcon(R.drawable.ms_volume_off, svc.getString(R.string.chat_read_aloud), Ui.MUTED, v -> {
            boolean on = !Prefs.speakReplies(svc);
            Prefs.setSpeakReplies(svc, on);
            if (!on) Voice.stopSpeaking();
            Toast.makeText(svc, on ? R.string.chat_read_aloud_on : R.string.chat_read_aloud_off, Toast.LENGTH_SHORT).show();
            updateHeader();
        });
        // long-press: which voice reads (the phone's engine, ChatGPT or ElevenLabs), on the Voice settings it lives on
        speakerIcon.setOnLongClickListener(v -> {
            collapse(); // (the panel would stay over the settings)
            startOnHost(new android.content.Intent(svc, SetupActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("page", "voice"));
            return true;
        });
        top.addView(speakerIcon);
        top.addView(toolIcon(R.drawable.ms_add, svc.getString(R.string.bubble_new_chat), Ui.MUTED, v -> showNewChat(false)));
        top.getChildAt(top.getChildCount() - 1).setOnLongClickListener(v -> {
            showNewChat(true);
            return true;
        });
        expandIcon = toolIcon(R.drawable.ms_open_in_full, svc.getString(R.string.bubble_open_in_app), Ui.MUTED, v -> openInApp(false));
        top.addView(expandIcon);
        closeIcon = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), Ui.MUTED, v -> collapse());
        top.addView(closeIcon);
        panel.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        View line = new View(windowContext);
        headLine = line;
        line.setBackgroundColor(Ui.OUTLINE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        llp.topMargin = dp(8);
        llp.leftMargin = llp.rightMargin = -dp(12);
        panel.addView(line, llp);
        // how this chat asks before the agent's actions, as on the chat screen; changed there (the user's own choice,
        // made on a sheet), so a tap opens the chat with that sheet
        approvals = Ui.approvalsLine(windowContext);
        approvals.setOnClickListener(v -> openChatSheet("approvals"));
        approvals.setMinimumHeight(dp(44));
        LinearLayout.LayoutParams apl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        apl.leftMargin = apl.rightMargin = -dp(12);
        panel.addView(approvals, apl);

        // Tapping the conversation hides the keyboard, messages included: they take the touch themselves (a
        // listener on the scroll view only saw taps between them), so it's checked before they get it.
        scroll = new ScrollView(windowContext) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && keyboardVisible()) hideKeyboard();
                return super.dispatchTouchEvent(e);
            }
        };
        messages = new LinearLayout(windowContext);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPaddingRelative(0, dp(8), 0, dp(8));
        scroll.addView(messages);
        // the user scrolled up to read: new messages don't pull the chat down meanwhile (issue #73). At the end, it
        // stays there as the chat grows, once laid out (a post before the layout fell short of a long reply)
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            boolean was = pinned;
            pinned = y + scroll.getHeight() >= messages.getHeight() - dp(160);
            // back at the end: what piled up while the user read goes now (kept meanwhile, so the text stayed put)
            if (pinned && !was && messages.getChildCount() > Sessions.PAGE) scroll.post(this::scrollToEnd);
        });
        final int[] endSeen = new int[2]; // {children, the last one's height} at the last layout
        messages.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int n = messages.getChildCount(), last = n > 0 ? messages.getChildAt(n - 1).getHeight() : 0;
            boolean grewAtEnd = n != endSeen[0] || last != endSeen[1]; // (not a step or a card opened further up)
            endSeen[0] = n;
            endSeen[1] = last;
            if (pinned && grewAtEnd && b - t != ob - ot) scroll.scrollTo(0, b - t);
        });
        helpersList = new LinearLayout(windowContext);
        helpersList.setOrientation(LinearLayout.VERTICAL);
        helpersList.setBackground(Ui.rounded(windowContext, Ui.CARD, 12));
        helpersList.setPaddingRelative(dp(10), dp(4), dp(8), dp(4));
        helpersList.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        panel.addView(helpersList, hlp);
        scrollFrame = Ui.withJumpToEnd(windowContext, scroll, this::scrollToEnd);
        panel.addView(scrollFrame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        listScroll = new ScrollView(windowContext);
        sessionList = new LinearLayout(windowContext);
        sessionList.setOrientation(LinearLayout.VERTICAL);
        sessionList.setPaddingRelative(0, dp(8), 0, dp(8));
        listScroll.addView(sessionList);
        listScroll.setVisibility(View.GONE);
        panel.addView(listScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        confirmCard = new LinearLayout(windowContext);
        confirmCard.setOrientation(LinearLayout.VERTICAL);
        confirmCard.setPaddingRelative(dp(14), dp(4), dp(14), dp(14));
        confirmCard.setBackground(rounded(Ui.CARD, 22, Ui.ACCENT, 1));
        confirmLabel = new TextView(windowContext);
        confirmLabel.setText(R.string.card_label_approval);
        confirmLabel.setLetterSpacing(0.06f);
        confirmLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        confirmLabel.setTextColor(Ui.ACCENT_TEXT);
        confirmLabel.setTypeface(Ui.sans(windowContext, 600));
        // a card on its own has no header with the panel's X: its own one hides the panel, the card waits in the pill
        LinearLayout labelRow = new LinearLayout(windowContext);
        cardTight = false;
        cardLabelRow = labelRow;
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.setMinimumHeight(dp(44));
        labelRow.addView(Ui.icon(windowContext, R.drawable.ms_shield_person, Ui.ACCENT_TEXT, 20));
        confirmLabel.setPaddingRelative(dp(10), 0, 0, 0);
        labelRow.addView(confirmLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        cardHide = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), Ui.MUTED, v -> collapse());
        cardHide.setVisibility(View.GONE);
        labelRow.addView(cardHide, new LinearLayout.LayoutParams(dp(44), dp(44)));
        confirmCard.addView(labelRow);
        confirmText = new TextView(windowContext);
        confirmText.setTextColor(Ui.TEXT);
        confirmText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        confirmText.setPaddingRelative(dp(14), dp(12), dp(14), dp(12));
        confirmText.setBackground(rounded(Ui.BG, 14, 0, 0)); // (what is asked, apart from Buddy's own words)
        // long texts and a question's answers scroll inside the card, so the card's buttons and the composer
        // always stay in the panel, landscape included (cardRoom)
        ScrollView cs = new ScrollView(windowContext) {
            @Override
            protected void onMeasure(int w, int h) {
                // smaller while the user types an answer or change, so the text field stays above the keyboard
                float cap = changing ? 0.12f : 0.5f;
                int most = Math.min((int) (screen().height() * cap), cardRoom);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
            }
        };
        cs.setScrollbarFadingEnabled(false); // (more of the text below: its bar stays in sight)
        cardScroll = cs;
        LinearLayout body = new LinearLayout(windowContext);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(confirmText, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // a question's answers, one button each (filled in by showCard)
        confirmOptions = new LinearLayout(windowContext);
        confirmOptions.setOrientation(LinearLayout.VERTICAL);
        body.addView(confirmOptions, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        cs.addView(body);
        confirmCard.addView(cs, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // a notification rule's countdown: the card approves itself when it runs out; Wait for me, or a tap, stops it
        countdownRow = new CountdownRow(windowContext, this::stopCountdown);
        countdownRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams cdp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cdp.topMargin = dp(12);
        confirmCard.addView(countdownRow, cdp);
        LinearLayout row = new FitRow(windowContext, dp(8)); // (stacked when the buttons don't fit: issue #69)
        confirmRow = row;
        row.setGravity(Gravity.END);
        Button deny = actionButton(svc.getString(R.string.card_deny), Ui.ERR_SOFT);
        confirmDeny = deny;
        deny.setTextColor(Ui.ERR);
        deny.setOnClickListener(v -> answerConfirm(false));
        Button approve = actionButton(svc.getString(R.string.card_approve), Ui.ACCENT);
        confirmApprove = approve;
        approve.setOnClickListener(v -> answerConfirm(true));
        for (Button b : new Button[]{deny, approve}) b.setMinHeight(dp(50));
        // the two share the card's width, as on the chat screen, with Change in a row of its own under them
        row.addView(deny, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        // a question's "Type my own answer" shares the bottom row with Skip, after it as on the chat screen, so it
        // takes no row of its own
        confirmOwn = optionButton(svc.getString(R.string.chat_type_own_answer), true, v -> startChange());
        LinearLayout.LayoutParams ownLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2);
        ownLp.setMarginStart(dp(8));
        confirmOwn.setVisibility(View.GONE);
        row.addView(confirmOwn, ownLp);
        // (and Change, on a wide panel too short for a row of its own: see tightCard)
        confirmChangeIn = actionButton(svc.getString(R.string.card_change), Ui.CARD2);
        confirmChangeIn.setOnClickListener(v -> startChange());
        confirmChangeIn.setVisibility(View.GONE);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        inLp.setMarginStart(dp(8));
        row.addView(confirmChangeIn, inLp);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f);
        alp.setMarginStart(dp(10));
        row.addView(approve, alp);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(12);
        confirmCard.addView(row, rlp);
        // Change: the user types or says what to change, and the agent gets that back instead of a yes/no
        confirmChange = actionButton(svc.getString(R.string.card_change), Ui.CARD);
        confirmChange.setOnClickListener(v -> startChange());
        LinearLayout.LayoutParams changeLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        changeLp.topMargin = dp(4);
        changeLp.bottomMargin = -dp(8); // (words alone need less room under them than a button's box)
        confirmCard.addView(confirmChange, changeLp);
        confirmCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        panel.addView(confirmCard, clp);
        // under it, as on the chat screen: what the chat's state shows over the message box (ChatCards)
        // (it scrolls: a third of the panel at most, less when the composer wouldn't fit, see the panel's onMeasure)
        stateBox = new LinearLayout(windowContext);
        stateBox.setOrientation(LinearLayout.VERTICAL);
        stateKey = null;
        stateScroll = new ScrollView(windowContext) {
            @Override
            protected void onMeasure(int w, int h) {
                int most = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? stateRoom
                        : Math.min(MeasureSpec.getSize(h) / 3, stateRoom);
                super.onMeasure(w, most == Integer.MAX_VALUE ? h : MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
            }
        };
        stateScroll.addView(stateBox, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        stateScroll.setVisibility(View.GONE);
        panel.addView(stateScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // over the message box, as on the chat screen (StatusLine): what goes on and for how long, and Stop (Stop all for
        // a team; Auto's Next when it applies); a tap opens the chat in the app, where the line shows the command or the
        // members at work
        strip = new StatusLine(windowContext);
        strip.setOnClickListener(v -> openInApp(false));
        strip.stop.setOnClickListener(v -> stop());
        // Auto: an agent waiting long for its model's answer can be skipped (WorkLine.showsNext)
        nextBtn = WorkLine.pill(svc, svc.getString(R.string.auto_skip), Ui.ACCENT_TEXT, Ui.ACCENT_SOFT);
        nextBtn.setContentDescription(svc.getString(R.string.auto_skip_desc));
        nextBtn.setVisibility(View.GONE);
        nextBtn.setOnClickListener(v -> {
            nextBtn.setVisibility(View.GONE);
            hub.skip(sessions.current);
        });
        LinearLayout.LayoutParams nbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44));
        nbp.setMarginEnd(dp(6));
        strip.addView(nextBtn, strip.getChildCount() - 1, nbp);
        strip.setVisibility(View.GONE);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stp.bottomMargin = dp(8);
        panel.addView(strip, stp);
        // while a model on this phone loads, reads or writes for this chat: the engine's card, as on the chat screen,
        // in the strip's place (its fold is the chat's, here and there)
        engineCard = new EngineUi.ChatCard(windowContext, this::stop, () -> {
            EngineUi.toggle(sessions.current.id);
            engineCard.fold(EngineUi.folded(sessions.current.id));
            paintStrip();
        });
        engineCard.view.setBackground(rounded(Ui.CARD, 18, 0, 0));
        engineCard.view.setVisibility(View.GONE);
        LinearLayout.LayoutParams ecp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ecp.bottomMargin = dp(8);
        panel.addView(engineCard.view, ecp);

        // composer: one pill with the text field, a mic and a round send button (like the chat screen)
        // the message box, as on the chat screen: the text on top, and under it a bar with attach, the model chip, paste,
        // live voice, the mic and send
        LinearLayout box = new LinearLayout(windowContext);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(rounded(Ui.CARD, 26, Ui.OUTLINE, 1));
        LinearLayout inputRow = new LinearLayout(windowContext);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        // attachments are picked in the app (camera, gallery, files), with this chat and draft open
        android.widget.ImageButton attach = Ui.iconButton(windowContext, R.drawable.ms_attach_file, svc.getString(R.string.bubble_attach), Ui.MUTED);
        attach.setOnClickListener(v -> openInApp(true));
        FrameLayout chipBox = new FrameLayout(windowContext);
        chipBox.addView(modelChip, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START));
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        cbp.setMarginStart(dp(2));
        cbp.setMarginEnd(dp(6));
        // While the mic is held, "‹ Slide to cancel" shows here, by the thumb
        heldBox = chipBox;
        inputRow.addView(chipBox, cbp);
        inputRow.addView(attach, new LinearLayout.LayoutParams(dp(40), dp(40))); // Right of the chip
        attachButton = attach;
        ManualMic.animateRow(inputRow); // (Send comes and goes smoothly)
        RichEditText field = new RichEditText(windowContext);
        Ui.caret(field);
        field.onImages(this::pasteImages); // from the keyboard's clipboard, say (issue #6)
        input = field;
        input.setHint(svc.getString(R.string.chat_input_hint, "Buddy")); // (the chat's, once it is loaded: paintHint)
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setTypeface(Ui.sans(windowContext, 400));
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        // (never the keyboard's own full-screen text box, which some keyboards open in landscape over the whole panel)
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setPaddingRelative(dp(12), dp(10), dp(12), dp(4));
        input.setBackground(null);
        input.setOnFocusChangeListener((v, has) -> {
            refit();
            updatePaste();
        });
        root.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
            refit();
            updatePaste();
        });
        // a quoted reply waits above the text, in a box of its own, until sent or taken away (as on the chat screen)
        quoting = new Ui.Quoting(windowContext);
        LinearLayout.LayoutParams qbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        qbp.setMargins(dp(8), dp(6), dp(6), 0);
        box.addView(quoting.view, qbp);
        box.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // Android shows no Copy/Paste menu in an overlay window: a Paste button shows while something is copied
        paste = Ui.iconButton(windowContext, R.drawable.ms_content_paste, svc.getString(R.string.bubble_paste), Ui.MUTED);
        paste.setOnClickListener(v -> pasteClip());
        paste.setVisibility(View.GONE);
        inputRow.addView(paste, new LinearLayout.LayoutParams(dp(40), dp(40)));
        clipboardListener = () -> input.post(this::updatePaste);
        svc.getSystemService(ClipboardManager.class).addPrimaryClipChangedListener(clipboardListener);
        // holding the field would select a word with handles, which misbehave over the keyboard in an overlay
        input.setLongClickable(false);
        // live voice (Codex chats, see CodexLive): shown by paintLive for the chat on screen
        live = Ui.iconButton(windowContext, R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), Ui.MUTED);
        live.setOnClickListener(v -> startLive());
        live.setVisibility(View.GONE);
        inputRow.addView(live, new LinearLayout.LayoutParams(dp(40), dp(40)));
        // The language the mic listens for, beside it (a tap: the next one), with two or more
        langChip = Ui.monoText(windowContext, "", 10, Ui.MUTED);
        langChip.setGravity(Gravity.CENTER);
        langChip.setPaddingRelative(dp(4), 0, dp(2), 0);
        langChip.setMinWidth(dp(40)); // (as wide as the row's other buttons, for the finger)
        langChip.setBackgroundResource(Ui.ripple(windowContext, true));
        langChip.setOnClickListener(v -> nextLanguage());
        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        inputRow.addView(langChip, lcp);
        paintLang();
        mic = new ImageButton(windowContext);
        mic.setImageResource(R.drawable.ms_mic_fill); // Filled, as on WhatsApp
        mic.setContentDescription(svc.getString(R.string.bubble_talk));
        mic.setScaleType(ImageView.ScaleType.CENTER);
        mic.setOnClickListener(v -> manualMic.tap()); // By hand, like WhatsApp's (ManualMic)
        manualMic.attach(mic);
        LinearLayout.LayoutParams mcp = new LinearLayout.LayoutParams(dp(46), dp(46)); // a little bigger than Send
        mcp.setMarginEnd(dp(4));
        inputRow.addView(mic, mcp);
        mic.setBackground(ManualMic.idleCircle()); // idle look; micIdle() needs the current chat, which isn't loaded yet
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(ManualMic.symbol()));
        final ImageButton send = new ImageButton(windowContext);
        send.setImageResource(R.drawable.ms_arrow_upward);
        send.setContentDescription(svc.getString(R.string.bubble_send));
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setOnClickListener(v -> send());
        field.onEnter(() -> { // (as Send: nothing with an empty box or while the mic records)
            if (send.getVisibility() == View.VISIBLE) send();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(46), dp(46)); // (in the mic's place, as big)
        slp.setMarginEnd(dp(4));
        inputRow.addView(send, slp);
        Runnable paintSend = () -> {
            boolean has = input.getText().toString().trim().length() > 0 && !manualMic.active(); // (recording: no Send)
            send.setBackground(circle(has ? Ui.ACCENT : Ui.CARD2, 0, 0));
            send.setImageTintList(android.content.res.ColorStateList.valueOf(has ? ManualMic.symbol() : Ui.MUTED));
            // With nothing written, only the mic; with something, Send beside it, and the mic stays (a dictation goes
            // after the text). Recording, Send keeps its place unseen: nothing moves under the thumb
            send.setVisibility(has ? View.VISIBLE : manualMic.active() && send.getVisibility() != View.GONE ? View.INVISIBLE : View.GONE);
            if (!manualMic.active()) {
                mic.setVisibility(View.VISIBLE);
                langChip.setVisibility(Prefs.voiceLangs(svc).split(",").length > 1 ? View.VISIBLE : View.GONE);
            }
        };
        paintSend.run();
        paintSendNow = paintSend;
        composerRow = inputRow;
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                paintSend.run();
            }
        });
        box.addView(inputRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        composer = box;
        voiceBar = new VoiceBar(windowContext, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                if (manualMic.active()) manualMic.trash();
                else Voice.stopListening();
            }

            @Override
            public void send() {
                if (manualMic.active()) manualMic.send();
                else Voice.finishListening();
            }

            @Override
            public void stop() {
                if (manualMic.active()) manualMic.stop();
                else Voice.interruptListening(); // (its listener keeps the words as a draft)
            }
        });
        voiceBar.setVisibility(View.GONE);
        voiceBar.useHintIn(heldBox);
        voiceBar.useComposer(box);
        // Above the composer, so while the mic is held its lock shows over it
        panel.addView(voiceBar, panel.indexOfChild(box), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        liveBar = new VoiceBar(windowContext, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                CodexLive.end(null);
            }

            @Override
            public void send() {
            }

            @Override
            public void stop() {
            }
        }, true);
        liveBar.setVisibility(View.GONE);
        panel.addView(liveBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        liveListener = new CodexLive.Ui() {
            @Override
            public void onLevel(float level) {
                if (CodexLive.on(sessions.current)) liveBar.level(level);
            }

            @Override
            public void onLine(String text) {
                if (CodexLive.on(sessions.current)) liveBar.setHeard(text);
            }

            @Override
            public void onStatus(String status) {
                if (CodexLive.on(sessions.current)) liveBar.setLiveStatus(status);
                else paintLive(); // ended: the composer comes back at once
            }
        };
        CodexLive.addUi(liveListener);
    }

    // ---- a card in a short panel (a phone on its side, or with the keyboard open): what it asks and its buttons stay in
    // sight, and so does the message box while the user types a change; the rest is back once the card is answered

    private LinearLayout confirmRow, cardLabelRow;
    private View headRow, headLine;
    /**
     * What the panel gives up for the card: 0 nothing, 1 the lines around the chat (approvals, helpers, state, running),
     * 2 also the message box, or while the user types the header, 3 (typing only) the card too. They are only measured
     * at nothing (see gives): whether each shows is still its own matter.
     */
    private int giving;
    /** The card is drawn smaller, and whether Change is in the row of the other two. */
    private boolean cardTight, changeInRow;

    /** The message box is in use: the keyboard has its room, the user writes a change, or the mic records. */
    private boolean typing() {
        return changing || root.getPaddingBottom() > 0 || manualMic.active();
    }

    private boolean gives(View v) {
        if (giving == 0) return false;
        if (v == approvals || v == helpersList || v == stateScroll || v == strip || v == engineCard.view) return true;
        if (giving < 2) return false;
        return typing() ? v == headRow || v == headLine || giving > 2 && v == confirmCard : v == composer;
    }

    private boolean giveMore() {
        if (giving == 0 || giving > 2 || giving == 2 && !(typing() && (changing || asking))) return false;
        giving++;
        return true;
    }

    /** The room the card wants at its full size, with a few lines of its text (as last measured). */
    private int cardNeeds() {
        int px = dp(18 + 44 + 12 + 50 + 8) + Math.min(cardScroll.getChildAt(0).getMeasuredHeight(), dp(asking ? 160 : 96));
        if (!asking && !changing) px += dp(40); // (Change's own row)
        if (countdownRow.getVisibility() == View.VISIBLE) px += dp(12) + countdownRow.getMeasuredHeight();
        if (!changeInRow && confirmRow.getOrientation() == LinearLayout.VERTICAL) px += dp(58); // (its buttons stacked)
        return px;
    }

    /** The card smaller, or at its full size; wide: Change fits beside Deny and Approve then. True: it changed. */
    private boolean tightCard(boolean tight, boolean wide) {
        boolean in = tight && wide, changed = tight != cardTight || in != changeInRow;
        if (tight != cardTight) {
            cardTight = tight;
            cardLabelRow.setMinimumHeight(dp(tight ? 24 : 44));
            for (Button b : new Button[]{confirmDeny, confirmApprove}) b.setMinHeight(dp(tight ? 44 : 50));
            for (View v : new View[]{countdownRow, confirmRow}) {
                ((LinearLayout.LayoutParams) v.getLayoutParams()).topMargin = dp(tight ? 8 : 12);
                v.requestLayout();
            }
        }
        changeInRow = in;
        paintChange();
        // (a countdown says itself what the label does; "1 of 3" and a card's X stay)
        int label = in && countdownRow.getVisibility() == View.VISIBLE && !cardOnly && queued.isEmpty() ? View.GONE : View.VISIBLE;
        if (label != cardLabelRow.getVisibility()) {
            cardLabelRow.setVisibility(label);
            changed = true;
        }
        return changed;
    }

    /** Change, where it goes now: not for a question, nor while the change is being typed. */
    private void paintChange() {
        boolean can = !asking && !changing;
        confirmChange.setVisibility(can && !changeInRow ? View.VISIBLE : View.GONE);
        confirmChangeIn.setVisibility(can && changeInRow ? View.VISIBLE : View.GONE);
    }

    private LinearLayout composer;
    private VoiceBar voiceBar;
    /** Live voice: the button in the composer, and the bar in its place during a call in the chat on screen. */
    private ImageButton live;
    private VoiceBar liveBar;
    /** A live voice call was on when the bubble last decided whether it shows. */
    private boolean liveUp;

    /** The live button for Codex chats, and the live bar instead of the composer while this chat has the call. */
    private void paintLive() {
        if (root != null && CodexLive.on() != liveUp) applyEnabled(); // a call began or ended: the bubble stays up for it (see there)
        if (liveBar == null) return;
        Sessions.Session ses = sessions.current;
        live.setVisibility(CodexLive.available(svc, ses) && !manualMic.active() ? View.VISIBLE : View.GONE); // (not while the mic records)
        boolean on = CodexLive.on(ses) && !showingList;
        boolean shown = liveBar.getVisibility() == View.VISIBLE;
        if (on) {
            if (!shown) {
                if (voiceBar.getVisibility() == View.VISIBLE) Voice.stopListening();
                liveBar.begin(null);
                hideKeyboard();
            }
            liveBar.setLiveStatus(CodexLive.statusText());
            liveBar.since(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - CodexLive.started()));
            liveBar.setVisibility(View.VISIBLE);
            voiceBar.setVisibility(View.GONE);
            composer.setVisibility(View.GONE);
        } else if (shown) {
            liveBar.setVisibility(View.GONE);
            composer.setVisibility(showingList ? View.GONE : View.VISIBLE);
        }
    }

    /** The live button: talk with this chat's Codex out loud (see CodexLive). */
    private void startLive() {
        if (!Voice.micAllowed(svc)) {
            // only an activity can ask for the microphone permission
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            startOnHost(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return;
        }
        String err = CodexLive.start(svc, sessions.current);
        if (err != null) toast(err);
        paintLive();
    }

    private void showVoiceBar(boolean on) {
        if (on) voiceBar.begin(null);
        voiceBar.setVisibility(on ? View.VISIBLE : View.GONE);
        composer.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private boolean externalHost() {
        return displayId != android.view.Display.DEFAULT_DISPLAY;
    }

    private int[] externalPosition(Rect area) {
        android.content.SharedPreferences prefs = svc.getSharedPreferences("buddy_external_bubble", Context.MODE_PRIVATE);
        int x = prefs.contains("x_dp") ? dp(prefs.getInt("x_dp", 0)) : area.width() - dp(90);
        int y = dp(prefs.getInt("y_dp", 40));
        return new int[]{DesktopBubbleLayout.clamp(x, dp(6), area.width() - dp(86)),
                DesktopBubbleLayout.clamp(y, dp(6), area.height() - dp(86))};
    }

    private void saveExternalPosition(int x, int y) {
        float density = windowContext.getResources().getDisplayMetrics().density;
        svc.getSharedPreferences("buddy_external_bubble", Context.MODE_PRIVATE).edit()
                .putInt("x_dp", Math.round(x / density)).putInt("y_dp", Math.round(y / density)).apply();
    }

    private void applyCollapsedParams() {
        Rect screen = screen();
        int[] pos = Prefs.bubblePos(svc);
        boolean right = pos[0] != 0;
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        // Anchor to the nearest edge so the status pill grows toward the middle of the screen.
        lp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
        collapsed.setLayoutDirection(right ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        lp.x = dp(6);
        lp.y = Math.max(dp(40), Math.min(pos[1], screen.height() - dp(120)));
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0) | dimFlags();
        if (externalHost()) {
            int[] xy = externalPosition(usable());
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            collapsed.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            lp.x = xy[0];
            lp.y = xy[1];
            lp.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            lp.setFitInsetsTypes(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
        }
    }

    /** Called when windows change; keeps the expanded panel above the on-screen keyboard. */
    /**
     * Keep the panel above the keyboard frame by frame: the window gets the keyboard's height as it
     * slides (insets animation), so the panel shrinks with it instead of jumping afterwards.
     */
    private void followKeyboard() {
        root.setWindowInsetsAnimationCallback(new android.view.WindowInsetsAnimation.Callback(
                android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
            @Override
            public android.view.WindowInsets onProgress(android.view.WindowInsets insets,
                                                         java.util.List<android.view.WindowInsetsAnimation> running) {
                applyIme(insets);
                return insets;
            }
        });
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            applyIme(insets);
            return insets;
        });
    }

    /** The keyboard's height as the window last reported it (0: hidden, or not reported). */
    private int insetIme;
    /**
     * How much the keyboard covered the panel when it was last up, per orientation and panel size (0: not seen yet),
     * and until when (uptimeMillis) that much room stays for a keyboard the panel just asked for (issue #7).
     */
    private final int[] lastKeyboard = new int[4];
    private long keyboardDue;
    private final Runnable keyboardLate = this::fitKeyboard;

    private int keyboardSlot() {
        Rect sc = screen();
        return (sc.width() > sc.height() ? 2 : 0) + ("compact".equals(Prefs.panelSize(svc)) ? 1 : 0);
    }

    private void applyIme(android.view.WindowInsets insets) {
        insetIme = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
        fitKeyboard();
    }

    /**
     * Where the accessibility service sees the keyboard's top (0: no keyboard), and its bottom. Only a keyboard along
     * the bottom of the screen covers the panel: the floating bar a keyboard app shows beside a physical keyboard, or
     * a floating keyboard, sits elsewhere, and room made for it from its top squeezed the panel to nothing (issue #88).
     */
    void onKeyboardTop(int top, int bottom) {
        if (top > 0 && bottom < usable().bottom - dp(48)) top = 0; // (above a taskbar or a tall navigation bar: still along the bottom)
        if (top == imeTop) return;
        imeTop = top;
        fitKeyboard();
        // focus may still be settling (the panel just opened): check again shortly
        root.removeCallbacks(lateFit);
        if (top > 0) root.postDelayed(lateFit, 350);
    }

    private final Runnable lateFit = this::fitKeyboard;

    /**
     * Keep the composer above the keyboard: pad the open panel by the keyboard's height. The window's own
     * insets slide it smoothly, but they come late (or not at all) over some apps, so the keyboard's position
     * on screen counts too (only for Buddy's own text field, not when another app's is focused).
     */
    private void fitKeyboard() {
        if (!expanded || passThrough) return;
        int kb = insetIme;
        if (imeTop > 0 && input != null && input.hasFocus() && root.hasWindowFocus()) {
            int[] loc = new int[2];
            root.getLocationOnScreen(loc);
            kb = Math.max(kb, loc[1] + root.getHeight() - imeTop);
        }
        int slot = keyboardSlot();
        if (SystemClock.uptimeMillis() < keyboardDue) kb = Math.max(kb, lastKeyboard[slot]); // still on its way
        else if (kb > 0) lastKeyboard[slot] = kb;
        // (a card on its own already sits above the navigation bar: only the rest of the keyboard needs room)
        int pad = kb > 0 ? Math.max(0, kb - (cardOnly ? lp.y : 0)) + dp(8) : 0;
        // and never so much that the panel has no room left for the message box and a few lines of the chat: a
        // keyboard that reports more than it covers (a landscape tablet, issue #88) can't hide the panel then
        int keep = Math.min(root.getHeight(), dp(120)); // (the message box and a line or two above it)
        if (root.getHeight() > 0 && pad > root.getHeight() - keep) pad = Math.max(0, root.getHeight() - keep);
        if (headButtons != null) headButtons.setVisibility(pad > 0 ? View.GONE : View.VISIBLE); // room for the chat
        if (root.getPaddingBottom() != pad) {
            root.setPaddingRelative(0, 0, 0, pad);
            followEnd();
        }
    }

    /** Buddy's text field or window gained or lost focus: check the composer is above the keyboard. */
    private void refit() {
        root.removeCallbacks(lateFit);
        root.postDelayed(lateFit, 350);
    }

    /**
     * How far the open panel stays from the screen's sides. "full" goes edge to edge (Android's own Back swipe still
     * works over it: the system takes it first); "compact" keeps clear of the edges, past the system's gesture areas,
     * for apps with their own side gestures (issue #3).
     */
    private int panelSide() {
        if (!"compact".equals(Prefs.panelSize(svc))) return 0;
        android.graphics.Insets edges = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsets(android.view.WindowInsets.Type.systemGestures());
        return Math.max(Math.max(edges.left, edges.right) + dp(8), usable().width() / 8);
    }

    private void applyExpandedParams() {
        // between the status bar and the navigation bar: an accessibility overlay is drawn above the navigation
        // bar, so a panel reaching into it hid Back, Home and Recents with 3-button navigation (issue #1)
        Rect usable = usable();
        lp.width = usable.width() - 2 * panelSide();
        // full height (in "compact", in portrait, that has Buddy's face above the panel and two buttons below it); the
        // keyboard is made room for by padding (fitKeyboard), only when it's for Buddy's own text field (not another
        // app's, e.g. while the agent types in Messenger)
        lp.height = cardOnly ? WindowManager.LayoutParams.WRAP_CONTENT : Math.max(dp(220), usable.height() - dp(8) - dp(8));
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.x = 0;
        lp.y = dp(8); // just under the status bar, so no strip of the app behind shows above the panel
        if (cardOnly) { // a card on its own sits at the bottom, where the thumb is and the keyboard comes up under it
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = screen().bottom - usable.bottom + dp(8);
        }
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0) | dimFlags();
        lp.dimAmount = 0.45f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.setBlurBehindRadius(dp(16));
        if (externalHost()) {
            int[] xy = externalPosition(usable);
            int[] panelFrame = DesktopBubbleLayout.panel(usable.width(), usable.height(), xy[0], xy[1],
                    dp(440), dp(560), dp(82), dp(8));
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.x = panelFrame[0];
            lp.y = panelFrame[1];
            lp.width = panelFrame[2];
            lp.height = panelFrame[3];
            lp.setFitInsetsTypes(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            lp.flags &= ~(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            lp.dimAmount = 0f;
        }
        // Buddy moves the panel itself (followKeyboard), so the system must not resize the window too
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
    }

    /**
     * "compact" in portrait looks like a messenger's chat heads: Buddy's face above the panel, Close and Open in the
     * app below it, and the screen behind dimmed. Only the look: the window stays clear of the screen edges, and a
     * touch outside it still reaches the app behind, so side gestures keep working (issue #3).
     */
    private boolean heads() {
        Rect sc = screen();
        return !externalHost() && "compact".equals(Prefs.panelSize(svc)) && sc.height() > sc.width();
    }

    /** The open chat heads dim (and, where the phone can, blur) what's behind; never while an agent looks or acts. */
    private int dimFlags() {
        if (menuOpen && !expanded && !passThrough) return WindowManager.LayoutParams.FLAG_DIM_BEHIND; // (the hold menu)
        if (!expanded || passThrough || !heads()) return 0;
        int f = WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm.isCrossWindowBlurEnabled()) {
            f |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        }
        return f;
    }

    /** The screen behind is dimmed now (an agent's screenshot waits for that to go). */
    boolean dimming() {
        return (lp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0;
    }

    /** Puts the panel in the window: on its own, or between Buddy's face and the two buttons (heads()). */
    private void placePanel() {
        boolean heads = heads();
        if (panel.getParent() != null) ((android.view.ViewGroup) panel.getParent()).removeView(panel);
        root.removeAllViews();
        expandIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        closeIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        headButtons = null;
        if (!heads) {
            // Fresh params: after heads() the panel still carries the column's (height 0, weight 1).
            root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            return;
        }
        LinearLayout col = new LinearLayout(windowContext);
        col.setOrientation(LinearLayout.VERTICAL);
        ImageView head = new ImageView(windowContext);
        Face.set(head, R.drawable.bubble_face);
        head.setContentDescription(svc.getString(R.string.bubble_close));
        head.setOnClickListener(v -> collapse());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(52), dp(52));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(10);
        col.addView(head, hp);
        col.addView(panel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout buttons = new LinearLayout(windowContext);
        buttons.addView(headButton(svc.getString(R.string.bubble_close), v -> collapse()));
        buttons.addView(new View(windowContext), new LinearLayout.LayoutParams(0, 1, 1));
        buttons.addView(headButton(svc.getString(R.string.bubble_open_in_app), v -> openInApp(false)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(12);
        col.addView(buttons, bp);
        headButtons = buttons;
        root.addView(col);
    }

    private Button headButton(String label, View.OnClickListener l) {
        Button b = actionButton(label, Ui.CARD2);
        b.setBackground(rounded(Ui.CARD2, 24, Ui.OUTLINE, 1));
        b.setPaddingRelative(dp(20), dp(10), dp(20), dp(10));
        b.setOnClickListener(l);
        return b;
    }

    /**
     * Where the system puts the panel's window differs by phone and orientation (in landscape it can start at the
     * top of the screen instead of under the status bar, leaving a gap at the bottom): once it's placed, a full-height
     * panel is made to end just above the navigation bar.
     */
    private void fitPanelHeight() {
        if (externalHost()) return; // the external-display widget already has a bounded height
        root.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (!expanded || cardOnly) return; // a card on its own takes the room it needs
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                int h = Math.max(dp(220), usable().bottom - dp(8) - loc[1]);
                if (Math.abs(h - lp.height) <= 1) return;
                lp.height = h;
                wm.updateViewLayout(root, lp);
            }
        });
    }

    /** The screen rotated: size the panel (or place the bubble) for the new orientation. */
    void onRotated() {
        radial.close(false); // (it was placed for the other orientation)
        layoutOptions();
        if (expanded) {
            placePanel(); // compact's chat heads are for portrait only
            applyExpandedParams();
        } else {
            applyCollapsedParams();
        }
        wm.updateViewLayout(root, lp);
        updateThumb();
        if (expanded) {
            fitPanelHeight();
            scrollToEnd();
        }
    }

    /**
     * The status line is one chat's step or reply: a tap on it or on the face opens that chat, not the one that was
     * open last (a waiting card picks its own chat, see showCard).
     */
    private void selectStatusChat() {
        if (pendingConfirm != null || noteListening || pill.getVisibility() != View.VISIBLE) return;
        if (!input.getText().toString().trim().isEmpty()) return; // a message begun in the open chat stays with it
        Sessions.Session s;
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        if (!svc.paused() && fresh && (controlling ? !activityBrowser : activityBrowser)) { // the line is a tool's step
            s = activityChat == null ? null : sessions.find(activityChat); // (see refreshStatus), null: not a chat's
            Sessions.Session parent = s == null || s.parent.isEmpty() ? null : sessions.find(s.parent);
            if (parent != null) s = parent; // a sub-agent works for its chat
        } else {
            s = hub.pillChat();
        }
        if (s == null || (s == sessions.current && !showingList)) return;
        showingList = false;
        if (s != sessions.current) hub.select(s);
        else renderCurrent();
    }

    void expand() {
        if (locked) { // never over the lock screen, whatever asked for it (a tap on the pill, a card): once unlocked
            openUnlocked = true;
            return;
        }
        if (expanded) return;
        radial.close(true); // (a card can come while the hold menu is open)
        Sessions.Session call = CodexLive.session(); // during a live call the bubble opens its chat (unless a chat
        if (call != null && call != sessions.current && pendingConfirm == null) hub.select(call); // asks for an OK)
        if (typedIn != cardChat && manualMic.listensNow()) leftAsker = true; // (words still on their way into that chat's box)
        if (showAsker()) {
            showingList = false;
            renderCurrent();
        } else if (thinkingDrawn != Prefs.thinkingOpen(svc)) {
            renderCurrent(); // ("Show thinking in full" was switched while the panel was folded)
        }
        expanded = true;
        svc.marks().setPanelOpen(true);
        root.setVisibility(View.VISIBLE);
        badge.setVisibility(View.GONE);
        // the panel's parts as they are now (folded, they aren't painted: some read files), its line's clock too
        refreshStatus();
        if (turnsStale) syncTurns();
        placePanel();
        // with Back/Home/Recents buttons the keyboard would cover them (it's layered above Buddy's overlay, so
        // above the navigation bar): open it only when the text field is tapped
        boolean keyboard = pendingConfirm == null && !sessions.current.running && !showingList && !navButtons();
        int room = keyboard ? lastKeyboard[keyboardSlot()] : 0;
        if (room > 0) {
            // room for the keyboard before it slides in, as much as it took last time: it can be slow to say where it
            // is, and the composer would sit under it until then (issue #7)
            keyboardDue = SystemClock.uptimeMillis() + 1200;
            root.setPaddingRelative(0, 0, 0, room + dp(8));
            root.removeCallbacks(keyboardLate);
            root.postDelayed(keyboardLate, 1250); // it didn't come after all: the room goes
        }
        applyExpandedParams();
        Voice.prepare(svc); // so the mic is quick
        wm.updateViewLayout(root, lp);
        fitPanelHeight();
        boolean right = Prefs.bubblePos(svc)[0] != 0;
        panel.setPivotX(headButtons != null ? lp.width / 2f : right ? lp.width : 0); // chat heads: from Buddy's face
        panel.setPivotY(0);
        panel.setScaleX(0.85f);
        panel.setScaleY(0.85f);
        panel.setAlpha(0f);
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setInterpolator(new OvershootInterpolator(0.9f)).setDuration(260).start();
        followEnd(); // opened again while reading further up: it stays there (issue #146)
        root.post(this::registerBack);
        updateViewing();
        if (keyboard) {
            input.requestFocus();
            input.postDelayed(() -> {
                InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
                imm.showSoftInput(input, 0);
            }, 150);
        }
    }

    void collapse() {
        if (!expanded) return;
        // The mic's bar pauses (Resume when back); other listening keeps the words as a draft
        // (paused with every word in, the listening on now is someone else's, a card's say: that too)
        boolean bar = manualMic.interrupt();
        if ((!bar || !manualMic.listensNow()) && Voice.listening()) Voice.interruptListening();
        expanded = false;
        leftAsker = false;
        closeMessageMenu();
        root.removeCallbacks(stripTick);
        svc.marks().setPanelOpen(false);
        updateViewing();
        unregisterBack();
        hideKeyboard();
        keyboardDue = 0;
        root.removeCallbacks(keyboardLate);
        root.removeAllViews();
        root.setPaddingRelative(0, 0, 0, 0);
        root.addView(collapsed);
        applyCollapsedParams();
        wm.updateViewLayout(root, lp);
        applyEnabled();
        popIn();
        if (themeDirty) restyle();
    }

    private boolean themeDirty;

    /** Appearance changed: rebuild the panel now, or on the next collapse if it's open. */
    void applyTheme() {
        themeDirty = true;
        if (!expanded) restyle();
    }

    private void restyle() {
        themeDirty = false;
        // The mic's recording pauses (its words still coming land in the new box) and comes back in the new panel;
        // the old panel's own listening (its bar goes with it) ends; any other (a chat's, talk, a card's) goes on
        boolean mic = manualMic.interrupt();
        if (!mic && voiceBar != null && voiceBar.getVisibility() == View.VISIBLE && Voice.listening()) Voice.stopListening();
        CharSequence draft = input.getText();
        String quoted = quoting.get();
        manualMic.rehost(manualMic.host()); // (the old panel's box and buttons left to it)
        boolean alone = cardOnly;
        cardOnly = false; // (the new panel has all its parts; what the old one's had shown is gone with them)
        beforeCardOnly.clear();
        buildPanel();
        input.setText(draft);
        quoting.set(quoted);
        if (manualMic.active()) manualMic.reshow();
        pill.setTextColor(Ui.TEXT);
        pill.setTypeface(Ui.sans(windowContext, 500));
        pill.setBackground(rounded(Ui.BG, 18, Ui.ACCENT, 1));
        thumb.restyle();
        renderedFor = null;
        if (showingList) renderSessionList();
        renderCurrent();
        if (pendingConfirm == null) return;
        // a card waits meanwhile: it is in the new panel too, on its own if it was
        paintCardLabel();
        fillCard();
        countdownRow.setVisibility(countdownEnd != 0 ? View.VISIBLE : View.GONE);
        cardOnly(alone);
        if (alone && changing) composer.setVisibility(View.VISIBLE);
        refreshStatus(); // (a step for the user to do: the pill says the card's words)
    }

    /** Recents or Home opened (the launcher came to the front): fold the panel back into the bubble. */
    void onLauncherShown() {
        if (expanded && pendingConfirm == null) collapse();
    }

    /** The bubble can be turned off in the app; it then only appears for approval cards. */
    void applyEnabled() {
        if (locked) manualMic.interrupt(); // the mic's recording pauses, also with a card up (the panel stays then)
        if (locked && expanded && pendingConfirm == null) collapse();
        // paused, it stays up (its pill resumes), unless the user dragged it onto ✕ during this pause (issue #72): then
        // the hidden-bubble notification has Resume and brings it back; left alone, the pause times out and the task stops
        // in Buddy's own screens it keeps out of the way (issue #73, "Hide while Buddy is open"). That takes away only
        // the two reasons that are about no one waiting: the bubble being switched on, and an agent operating the phone.
        // The second on purpose: Buddy is in front then, its chat shows each step, the "using your phone" notification
        // keeps its Stop, and touches inside Buddy never pause a task anyway (BuddyService.onScreenTouched), so nothing
        // of the pause flow hangs on the bubble there; the moment the agent opens another app it is back. A card or a
        // question, the open panel, a pause and listening bring or keep it up in Buddy as anywhere else. Not before
        // Buddy's first reply either: until then the setup card and the guide tell the user to tap the bubble. And not
        // during a live voice call, which only its own chat's screen can end otherwise.
        liveUp = CodexLive.on();
        boolean inBuddy = Screen.anyOpen() && Prefs.bubbleHideInApp(svc) && Prefs.hadReply(svc) && !noteListening && !liveUp;
        // a chat's card while Buddy lists it (the chat list's Waiting rows, or its own chat's inline card): it's there,
        // so no bubble over it (issue #73). A card from outside Buddy has no chat to show it in: the bubble does
        boolean cardListed = pendingConfirm != null && cardChat != null && inBuddy && (MainActivity.shown || hub.onScreen(cardChat));
        // (the assistant asked on the lock screen: it stays up there till that listening is done, issue #160)
        boolean show = talkLocked || (!locked && (((Prefs.bubbleEnabled(svc) || controlling) && !inBuddy) || expanded
                || (pendingConfirm != null && !cardListed)
                || (svc.paused() && !hiddenInPause) || talkListening)); // (it listens: it stays till that's done)
        boolean wasHidden = root.getVisibility() != View.VISIBLE;
        root.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && wasHidden && !expanded) popIn();
        else if (show && wasHidden) paintStrip(); // (its clock stood while hidden)
        if (!show) {
            radial.close(false);
            showDismissTarget(false);
            if (locked) {
                // (an instruction, or the panel's hands-free mic: with the pause on Off nothing else would end it, and its
                // words stay in the message box)
                boolean panel = !manualMic.active() && voiceBar != null && voiceBar.getVisibility() == View.VISIBLE;
                if (!talkListening && (noteListening || panel && Voice.listening())) Voice.interruptListening();
                else stopTalk(); // locked while listening: its waves stayed on screen (issue #71)
            }
        }
        updateThumb();
    }

    private boolean locked, controlling;
    /** Dragged onto ✕ while paused: it stays hidden until this pause ends (see applyEnabled). */
    private boolean hiddenInPause;

    /** An agent is operating the phone: show the bubble (even if hidden) in its "in control" state. */
    void setControlling(boolean on) {
        if (controlling == on) return;
        controlling = on;
        applyEnabled();
        refreshStatus();
    }

    /**
     * Paused or resumed (the hold menu, the pill, or on its own when the user took the phone): the pill and face say
     * so, and the bubble stays up while paused.
     */
    void onPauseChanged() {
        if (!svc.paused()) hiddenInPause = false; // a new pause shows it again
        applyEnabled();
        refreshStatus();
    }

    /** Hide everything on the lock screen; the service calls this on screen off / unlock. */
    void setLocked(boolean on) {
        if (locked == on) return;
        locked = on;
        applyEnabled();
        boolean open = openUnlocked;
        openUnlocked = false;
        if (!on && open) expand();
    }

    /** The panel was asked for while the phone was locked (see expand). */
    private boolean openUnlocked;

    /** The screen went dark: locked, and what was being said on the lock screen (the assistant) isn't listened to on. */
    void screenOff() {
        if (talkLocked) stopTalk();
        setLocked(true);
    }

    // ------------------------------------------------- drag-down to dismiss

    // A roomy window (so the grow animation never clips) holding a circle with a drawn ✕.
    // It is added before the bubble's window, so the bubble always stays on top of it.
    private FrameLayout dismissWindow;
    private ImageView dismissCircle;
    private boolean overTarget;

    // Full-screen, untouchable layer behind the target and bubble for the Tesla-coil effect.
    private ArcView arcs;

    private void createArcs() {
        arcs = new ArcView(windowContext);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        arcs.setVisibility(View.GONE);
        wm.addView(arcs, p);
    }

    private void feedArcs() {
        if (arcs == null || dismissCircle == null) return;
        arcs.setVisibility(View.VISIBLE);
        int[] t = targetCenter();
        arcs.update(lp.x + faceOffX, lp.y + lpToScreenY + faceOffY, t[0], t[1], overTarget);
    }

    /** Let the arcs die down, then hide the layer. */
    private void endArcs(boolean explode) {
        if (arcs == null) return;
        if (explode) arcs.explode();
        else arcs.stop();
        arcs.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (arcs.idle()) arcs.setVisibility(View.GONE);
                else arcs.postDelayed(this, 300);
            }
        }, 300);
    }

    /** The dismiss target drawn as an electrode: dark core and cyan rim; white-blue when Buddy is on it. */
    private GradientDrawable electrode(boolean hot) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        d.setGradientRadius(dp(hot ? 34 : 32));
        d.setColors(hot ? new int[]{0xFFFFFFFF, 0xFFBDF4FF, 0xFF4F8BFF}
                : new int[]{0xFF0B1424, 0xFF13284A, 0xFF2F7DD1});
        d.setStroke(dp(hot ? 2 : 1), hot ? 0xFFE8FBFF : 0xCC7DF9FF);
        return d;
    }

    private void createDismissTarget() {
        dismissWindow = new FrameLayout(windowContext);
        dismissCircle = new ImageView(windowContext);
        dismissCircle.setImageResource(R.drawable.ic_dismiss);
        dismissCircle.setScaleType(ImageView.ScaleType.CENTER);
        dismissCircle.setBackground(electrode(false));
        dismissCircle.setElevation(dp(4));
        dismissWindow.addView(dismissCircle, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(dp(110), dp(110),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(40);
        dismissWindow.setVisibility(View.GONE);
        wm.addView(dismissWindow, p);
    }

    private void showDismissTarget(boolean show) {
        if (dismissWindow == null) return;
        if (show && dismissWindow.getVisibility() == View.VISIBLE) return;
        if (show) {
            overTarget = false;
            dismissCircle.setScaleX(1f);
            dismissCircle.setScaleY(1f);
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.VISIBLE);
            dismissWindow.animate().alpha(1f).setDuration(120).start();
            dismissCircle.setBackground(electrode(false));
            dismissCircle.setColorFilter(0xFFFFFFFF);
            dismissCircle.setTranslationY(dp(70));
            dismissCircle.setScaleX(0.6f);
            dismissCircle.setScaleY(0.6f);
            dismissCircle.animate().translationY(0f).scaleX(1f).scaleY(1f)
                    .setInterpolator(new OvershootInterpolator(2.2f)).setDuration(320).start();
        } else {
            dismissWindow.animate().cancel();
            dismissCircle.animate().cancel();
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.GONE);
            dismissCircle.setTranslationY(0f);
        }
        updateThumb(); // out of the way while the bubble moves
    }

    /** Centre of the target, measured on screen (accounts for nav bar and insets). */
    private int[] targetCenter() {
        int[] loc = new int[2];
        dismissCircle.getLocationOnScreen(loc);
        return new int[]{loc[0] + dismissCircle.getWidth() / 2, loc[1] + dismissCircle.getHeight() / 2};
    }

    /** Offset from the window position (lp.x, lp.y) to the face's centre on screen, measured at drag start. */
    private int faceOffX, faceOffY, lpToScreenY;

    /** Is the bubble's top-left (x,y) near the target? Highlights it and returns true when close. */
    private boolean overDismiss(int x, int y) {
        if (dismissWindow == null || dismissWindow.getVisibility() != View.VISIBLE) return false;
        int[] t = targetCenter();
        boolean over = Math.hypot(x + faceOffX - t[0], y + lpToScreenY + faceOffY - t[1]) < dp(90);
        if (over != overTarget) {
            overTarget = over;
            dismissCircle.animate().scaleX(over ? 1.28f : 1f).scaleY(over ? 1.28f : 1f)
                    .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
            dismissCircle.setBackground(electrode(over));
            dismissCircle.setColorFilter(over ? 0xFF16305C : 0xFFFFFFFF); // dark ✕ on white-blue, light ✕ on the electrode
            showFace(over ? R.drawable.bubble_face_brace : R.drawable.bubble_face_fired);
            if (over) vibrate(15);
        }
        return over;
    }

    private void dismissToNotification() {
        vibrate(40);
        stopTalk(); // dragged away while listening: that ends it (issue #71)
        final View head = (View) face.getParent();
        // spin and shrink into the target, which pops and drops away
        head.animate().scaleX(0f).scaleY(0f).rotation(180f).alpha(0f)
                .setInterpolator(new AccelerateInterpolator(1.6f)).setDuration(240)
                .withEndAction(() -> {
                    Prefs.setBubbleEnabled(svc, false);
                    if (svc.paused()) hiddenInPause = true;
                    HiddenNotice.show(svc, svc.paused()); // (with Resume while paused: no pill shows it now)
                    applyCollapsedParams();
                    wm.updateViewLayout(root, lp);
                    applyEnabled();
                    head.setScaleX(1f);
                    head.setScaleY(1f);
                    head.setRotation(0f);
                    head.setAlpha(1f);
                    setWorking(!svc.paused() && (running || controlling), true);
                }).start();
        dismissCircle.animate().scaleX(1.45f).scaleY(1.45f).setDuration(110)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> dismissCircle.animate().scaleX(0f).scaleY(0f).translationY(dp(60))
                        .setInterpolator(new AccelerateInterpolator(1.8f)).setDuration(200)
                        .withEndAction(() -> showDismissTarget(false)).start())
                .start();
    }

    // ------------------------------------------------------------ motion

    private ValueAnimator windowAnim;

    /** Animate the bubble window to (x, y) in window coordinates. */
    private void animateWindowTo(int x, int y, long ms, android.animation.TimeInterpolator in, Runnable end) {
        if (windowAnim != null) windowAnim.cancel();
        final int x0 = lp.x, y0 = lp.y;
        windowAnim = ValueAnimator.ofFloat(0f, 1f);
        windowAnim.setDuration(ms);
        windowAnim.setInterpolator(in);
        windowAnim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            lp.x = Math.round(x0 + (x - x0) * f);
            lp.y = Math.round(y0 + (y - y0) * f);
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            followWaves();
        });
        windowAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (!cancelled && end != null) end.run();
            }
        });
        windowAnim.start();
    }

    /** Pop the bubble in from nothing (after unhiding, or closing the panel). */
    private void popIn() {
        View head = (View) face.getParent();
        head.setScaleX(0.2f);
        head.setScaleY(0.2f);
        head.setAlpha(0f);
        head.animate().scaleX(1f).scaleY(1f).alpha(1f).rotation(0f)
                .setInterpolator(new OvershootInterpolator(2.6f)).setDuration(380).start();
    }

    /*
     * Android 16 (targetSdk 36) delivers Back through OnBackInvokedDispatcher instead of
     * KEYCODE_BACK, so the panel registers a callback while it is open. Back first closes
     * the keyboard, then ends a "Change" answer, then collapses the panel. It never answers a
     * waiting card: like the panel's ✕, it only puts the panel away, and the card goes on
     * waiting (the bubble's label says so). Only Deny denies.
     */
    private final Runnable outsideCollapse = () -> {
        if (expanded && pendingConfirm == null) collapse();
    };
    private OnBackInvokedCallback backCallback;
    private OnBackInvokedDispatcher backDispatcher;

    private void registerBack() {
        // Android 13+ only; older versions deliver KEYCODE_BACK to dispatchKeyEvent.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (!expanded || backDispatcher != null) return;
        if (backCallback == null) {
            backCallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? new OnBackAnimationCallback() {
                        @Override
                        public void onBackStarted(BackEvent e) {
                            root.removeCallbacks(outsideCollapse); // it's a back gesture, not a tap outside
                        }

                        @Override
                        public void onBackInvoked() {
                            onBack();
                        }
                    }
                    : (OnBackInvokedCallback) this::onBack;
        }
        backDispatcher = root.findOnBackInvokedDispatcher();
        if (backDispatcher != null)
            // Overlay priority so Buddy sees every Back (including gesture start) and closes the keyboard itself.
            backDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback);
    }

    private void unregisterBack() {
        if (backDispatcher != null) backDispatcher.unregisterOnBackInvokedCallback(backCallback);
        backDispatcher = null;
    }

    private boolean keyboardVisible() {
        if (imeTop > 0) return true;
        WindowInsets insets = root.getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime());
    }

    private void onBack() {
        root.removeCallbacks(outsideCollapse);
        if (keyboardVisible()) hideKeyboard();
        else if (messageMenu != null) closeMessageMenu(); // (as Back closes the chat screen's sheet)
        else if (changing) endChange();
        else collapse();
    }

    private void hideKeyboard() {
        InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    /** Make the overlay invisible and untouchable while a gesture or screenshot runs. */
    void setPassThrough(boolean on) {
        if (passThrough == on) return;
        passThrough = on;
        root.setAlpha(on ? 0f : 1f);
        radial.setPassThrough(on);
        if (on) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp.flags = (lp.flags & ~(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_BLUR_BEHIND))
                | dimFlags();
        try {
            wm.updateViewLayout(root, lp);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ actions

    private boolean bindSendDisplay(Sessions.Session session) {
        if (displayId != android.view.Display.DEFAULT_DISPLAY && ExternalScreen.blocked(svc, displayId) != null) {
            toast("Unlock the external display before sending.");
            return false;
        }
        if (!ExternalScreen.bind(session.id, displayId)) {
            toast("Open a new chat to switch screens.");
            return false;
        }
        return true;
    }

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (answering()) { // typing while a question waits answers it
            input.setText("");
            answerChange(text);
            return;
        }
        if (!bindSendDisplay(boxChat())) return;
        sentAt = SystemClock.uptimeMillis(); // (its message shows, wherever the user was reading)
        Sessions.Session ses = boxChat();
        boolean note = ses.running; // (added to its run: the chat's own line says so, the panel closes)
        // (as the chat screen sends it, with no To picks: a member's own chat tells that member, a team's its leader)
        String err = hub.sendFromUser(ses, quoting.around(text), null, null, null); // (under the quote, if there is one)
        if (err != null) {
            toast(err);
            return;
        }
        input.setText("");
        quoting.set(null);
        if (note) toast(hub.noteLine(ses));
        if (ses != sessions.current) showListMode(); // (from under the chats list, where there is no message box else)
        collapse();
    }

    /**
     * The chat the message box is for, whose words are in it. It is the one shown, except under the chats list: a
     * dictation's bar stays up there, and another chat picked in the app meanwhile gets the box only once it is drawn.
     */
    private Sessions.Session boxChat() {
        return typedIn != null && sessions.find(typedIn.id) == typedIn ? typedIn : sessions.current;
    }

    /**
     * Send answers the waiting card instead of writing to the chat shown: it is that chat's own question, or the user
     * tapped Change or Type your own. A card that isn't the shown chat's gets only what is written once the box is its
     * (see lendBox): never that chat's words, nor the last ones of a dictation in it. With another chat opened by hand
     * in the panel, its box is its own.
     */
    private boolean answering() {
        return pendingConfirm != null && (cardChat == boxChat() ? changing || asking : drafts.lent());
    }

    /** The user opened another chat in the panel itself while a question waits there: it stays till the panel closes. */
    private boolean leftAsker;

    /**
     * A chat opened in the app is the panel's too (ChatHub.select). While a question waits, the panel stays with the
     * chat that asks, or goes back to it: what's typed under a question answers it, and must not go to that other chat.
     * False: the right one shows already.
     */
    private boolean showAsker() {
        if (pendingConfirm == null || !asking || leftAsker || cardChat == null || cardChat == sessions.current
                || sessions.find(cardChat.id) == null) return false;
        if (typedIn != cardChat) cardMovesBox(cardChat, false);
        sessions.select(cardChat);
        lendBox(); // (a half-typed answer is in its own chat's box again)
        return true;
    }

    /** The quote waiting over the message box (Ui.Quoting); another chat opened by hand takes it away. */
    private Ui.Quoting quoting;

    /** Quote: the reply goes over the message box, to be sent above what's typed, as on the chat screen. */
    private void quoteIntoBox(String text) {
        String q = Ui.quoteOf(text);
        if (q == null) return;
        quoting.set(q);
        input.requestFocus();
        input.setSelection(input.length());
        input.postDelayed(() -> {
            InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
            imm.showSoftInput(input, 0);
        }, 150);
    }

    /** Fork from here: a new chat with this one up to m, opened in the app, as the chat screen opens it. */
    private void fork(Sessions.Session ses, Sessions.Msg m) {
        Sessions.Session f = hub.fork(ses, ses.messages.indexOf(m));
        if (f == null) return;
        toast(svc.getString(R.string.chat_forked));
        collapse();
        startOnHost(new android.content.Intent(svc, ChatActivity.class).putExtra("id", f.id)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private ImageButton mic;
    private RadialMenu radial;
    private HoldRing holdRing;
    private boolean wasWorking;

    /** 2. A ring that fills while the bubble is held: the menu opens when it's full. */
    private final class HoldRing extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float progress;
        private ValueAnimator anim;

        HoldRing(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeWidth(dp(4));
        }

        void begin(long ms) {
            cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setStartDelay(90); // a quick tap shows nothing
            anim.setDuration(ms - 90);
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void cancel() {
            if (anim != null) anim.cancel();
            progress = 0;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (progress <= 0) return;
            float in = dp(3);
            android.graphics.RectF r = new android.graphics.RectF(in, in, getWidth() - in, getHeight() - in);
            p.setColor(Theme.withAlpha(Ui.ACCENT, 0x40));
            c.drawArc(r, 0, 360, false, p);
            p.setColor(Ui.ACCENT);
            c.drawArc(r, -90, 360 * progress, false, p);
        }
    }

    /** 1. The first few times a task starts: the hold menu peeks out ("Hold me") and slides back. */
    private void maybePeek() {
        if (expanded || Prefs.menuHinted(svc) || Prefs.peekCount(svc) >= 3 || radial.isOpen() || root.getVisibility() != View.VISIBLE) return;
        Prefs.addPeek(svc);
        face.postDelayed(() -> {
            if (expanded || radial.isOpen()) return;
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
            java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
            acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_peek_stop), true, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_mic_fill, svc.getString(R.string.menu_peek_add), false, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_peek_voice), false, () -> { }));
            radial.peek(cx, cy, cx > screen().width() / 2, usable(), acts);
        }, 900);
    }

    /** 3. Tapped (not held) while it talks or works: say, a few times, that holding gives Stop. */
    private void maybeTip() {
        if (Prefs.menuHinted(svc) || Prefs.tipCount(svc) >= 3) return;
        boolean speaking = Voice.isSpeaking(), working = running || controlling;
        if (!speaking && !working) return;
        Prefs.addTip(svc);
        toast(svc.getString(speaking ? R.string.bubble_tip_stop_voice : R.string.bubble_tip_hold_menu));
    }

    /** The hold menu is open: the screen behind is dimmed and the line beside the bubble says what goes on. */
    private boolean menuOpen;
    /** When it last closed (uptimeMillis): a touch on the bubble closes it before the bubble hears of that touch. */
    private long menuClosedAt;

    private void menuDim() {
        lp.dimAmount = 0.6f;
        lp.flags = (lp.flags & ~WindowManager.LayoutParams.FLAG_DIM_BEHIND) | dimFlags();
        refreshStatus(); // (it updates the window too)
    }

    /** Hold the bubble: what can be done right now, in a column out of it, Stop next to it. */
    private void openMenu() {
        vibrate(30);
        radial.close(false); // (open already: a screen reader's double-tap and hold; it says so before the new one opens)
        Prefs.setMenuHinted(svc);
        java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
        boolean paused = svc.paused(), working = running || controlling || paused;
        if (working) acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_stop_task), true, () -> {
            if (controlling || paused) svc.takeBackControl();
            else {
                hub.stopAll();
                toast(svc.getString(R.string.bubble_stopping));
            }
        }));
        if (paused) acts.add(new RadialMenu.Action(R.drawable.ic_play, svc.getString(R.string.menu_resume), false, svc::resume));
        else if (working) acts.add(new RadialMenu.Action(R.drawable.ic_pause, svc.getString(R.string.menu_pause), false, svc::pause));
        if (hub.runningCount() > 0) acts.add(new RadialMenu.Action(R.drawable.ms_mic_fill, svc.getString(R.string.menu_add_instruction), false, this::dictateNote));
        if (Voice.isSpeaking()) acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_stop_voice), false, Voice::stopSpeaking));
        // listens with the chat closed, like Tap the bubble to talk (opening the chat first lost the mic)
        if (hub.runningCount() == 0 && !CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.bubble_talk), false, () -> talk(false)));
        // the spoken conversation (CodexLive) next to Talk's one request; ended from here too
        if (CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.menu_end_live), true, () -> CodexLive.end(null)));
        else if (hub.runningCount() == 0 && liveReady()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), false, this::goLive));
        acts.add(new RadialMenu.Action(R.drawable.ms_forum, svc.getString(R.string.menu_open_chat), false, this::expand));
        acts.add(new RadialMenu.Action(R.drawable.ms_close, svc.getString(R.string.menu_hide), false, this::dismissToNotification));
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
        ((View) face.getParent()).animate().scaleX(1.12f).scaleY(1.12f).setDuration(160).start();
        menuOpen = true;
        radial.open(cx, cy, cx > screen().width() / 2, usable(), acts, () -> {
            ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            menuOpen = false;
            menuClosedAt = SystemClock.uptimeMillis();
            menuDim();
        });
        if (menuOpen) menuDim();
    }

    /** The bubble's 🎙 while a task runs: say something, it goes to the working agent (ChatHub.addNote). */
    private void dictateNote() {
        if (noteListening) {
            Voice.finishListening();
            return;
        }
        final Sessions.Session ses = hub.latestRunning();
        if (ses == null) {
            toast(svc.getString(R.string.bubble_nothing_running));
            return;
        }
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            startOnHost(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                noteDone();
                if (sessions.find(ses.id) != ses) return; // (its chat was deleted meanwhile: nothing brings it back)
                if (Voice.takeInterrupted()) { // (cut off: kept in the box, not added)
                    if (sessions.current == ses) keepInBox(text);
                    return;
                }
                boolean note = ses.running; // (over by now: the words go as a message, which the chat shows)
                String e = hub.addNote(ses, text);
                if (e != null) toast(e);
                else if (note) toast(hub.noteLine(ses));
            }

            @Override
            public void onEnd(String message) {
                noteDone();
                if (message != null) toast(message);
            }

            @Override
            public void onStatus(String status) {
                noteStatus(status == null ? svc.getString(R.string.bubble_listening_tap_done) : status);
            }
        });
        if (err != null) {
            toast(err);
            return;
        }
        noteListening = true;
        noteStatus(svc.getString(R.string.bubble_listening_tap_done));
    }

    // ------------------------------------------------- tap to talk, with the chat closed

    private boolean talkListening;
    /**
     * Talk started on the lock screen (the assistant, with "Only when unlocked" off): locking ends talk mode (issue
     * #71), but this one began locked, so it goes on there till it ends (issue #160).
     */
    private boolean talkLocked;
    private VoiceWaves waves;
    /** The chat an assistant request went to, till its run ends (see watchAssistReply); whether that run began. */
    private Sessions.Session assistChat;
    private boolean assistRan;
    private long assistAt;

    /**
     * A request asked with the assistant (the power button) gets its reply in the panel: the reply only flashed in the
     * pill for a few seconds, and one in text alone went unseen (issue #125). Locked, its end is a notification already.
     */
    private void watchAssistReply(Sessions.Session ses) {
        assistChat = ses;
        assistRan = ses.running;
        assistAt = SystemClock.uptimeMillis();
    }

    /** On every change of the chats: the assistant's chat finished its run with a reply, so the panel opens on it. */
    private void assistReplyCheck() {
        Sessions.Session s = assistChat;
        if (s == null) return;
        if (s.running) {
            assistRan = true;
            return;
        }
        if (!assistRan && SystemClock.uptimeMillis() - assistAt < 30_000) return; // (its run hasn't begun yet)
        // an Auto chat handing the message to its next route (or waiting for one): the reply comes from that run
        if (assistRan && s.lastReply.isEmpty() && (s.autoWaitAt != 0 || !s.autoPrompt.isEmpty())
                && SystemClock.uptimeMillis() - assistAt < 30 * 60_000) return;
        assistChat = null;
        // not over a card, an open panel or the chat's own screen; nor on the lock screen
        if (!assistRan || s.lastReply.isEmpty() || locked || expanded || pendingConfirm != null || hub.onScreen(s)
                || !sessions.all.contains(s)) return;
        showingList = false;
        if (s != sessions.current) hub.select(s);
        expand();
    }

    /** Buddy as the phone's assistant (AssistActivity): listen now (live: with live voice), or show what's waiting or running. */
    void assist(boolean live) {
        if (locked) { // no chat opens over the lock screen, whoever holds the phone: a card is its notification there,
            if (pendingConfirm != null) noticeWaitingCard(); // live voice goes on without the panel, else it listens
            else if (CodexLive.on()) return;                 // beside the bubble
            else if (live && liveReady()) goLive();
            else if (!talkListening) talk(true);
            return;
        }
        if (pendingConfirm != null || hub.runningCount() > 0 || CodexLive.on()) expand();
        else if (live && liveReady()) goLive();
        else if (expanded || !Prefs.bubbleEnabled(svc)) { // panel open, or the bubble switched off (dragged
            expand();                                       // onto ✕): the chat's own mic listens. (Only hidden because one of
            // Buddy's screens is open, it listens beside the bubble as anywhere: talk() brings it up for that.)
            if (!Voice.listening()) toggleMic();
        } else if (!talkListening) talk(true);
    }

    /** Live voice can start: it goes through Codex, which must be signed in (see CodexLive.available). */
    private boolean liveReady() {
        return SetupState.planSignedIn(svc, "codex");
    }

    /**
     * Live voice from the hold menu or the assistant, with its agent (Settings → Voice → Agent for live voice), not
     * whichever chat was last open (maybe another agent, or a slow local model): its latest chat when the user chose
     * to continue, otherwise a new one. Its bar shows.
     */
    private void goLive() {
        String agent = Prefs.liveAgent(svc);
        if (agent.isEmpty()) agent = Prefs.backend(svc);
        Sessions.Session last = CodexLive.last(svc, agent);
        leftAsker = true; // (the call's chat shows, also while another one's question waits)
        if (last != null) hub.select(last);
        else hub.create(agent); // and selected
        if (!locked) expand(); // (not over the lock screen)
        startLive();
    }

    /**
     * Listen without opening the chat: waves under the bubble, the words beside it, sent when you pause. assist: asked
     * by the assistant (the power button), whose reply then shows in the panel.
     */
    private void talk(final boolean assist) {
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_bubble));
            startOnHost(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        if (locked && expanded) { // (left open when the phone was locked: the bubble alone shows up there)
            collapse();
            openUnlocked = true;
        }
        final Sessions.Session origin = sessions.current; // (null: a new chat is made for it when it ends)
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                talkDone();
                Sessions.Session ses = sessions.current;
                // (another chat was opened meanwhile: the words were for the first one, and go nowhere else, not even
                // into the other's box: an incognito chat's words would end up there)
                if (origin != null && ses != origin) return;
                if (Voice.takeInterrupted()) { // (cut off: kept in the box, not sent)
                    keepInBox(text);
                    return;
                }
                if (ses == null) {
                    ses = hub.create(Prefs.backend(svc));
                    hub.select(ses);
                }
                if (!bindSendDisplay(ses)) {
                    keepInBox(text);
                    return;
                }
                sentAt = SystemClock.uptimeMillis();
                String e = hub.sendFromUser(ses, text, null, null, null); // (as typed: see send)
                if (e != null) {
                    toast(e);
                    keepInBox(text); // (refused: the words wait in the chat's box, as typed ones would)
                } else if (assist) watchAssistReply(ses);
            }

            @Override
            public void onEnd(String message) {
                talkDone();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                if (waves != null) waves.level(level);
            }

            @Override
            public void onStatus(String status) {
                if (waves != null) waves.setLive(status == null);
                noteStatus(status == null ? svc.getString(R.string.bubble_listening) : status);
            }
        });
        if (err != null) {
            toast(err);
            return;
        }
        talkListening = true;
        talkLocked = locked;
        noteListening = true; // the pill shows what's heard
        applyEnabled(); // (kept out of Buddy's own screens until now: it's up while it listens)
        noteStatus(svc.getString(R.string.bubble_listening));
        showWaves(true);
    }

    /** Words heard hands-free when the listening was cut off (the chat left, the length limit): a draft, after the box's. */
    private void keepInBox(String text) {
        if (input == null || text == null || text.trim().isEmpty()) return;
        if (typedIn != sessions.current) boxTo(sessions.current); // (picked while the chats list showed)
        String was = input.getText().toString().trim();
        input.setText(was.isEmpty() ? text.trim() : was + " " + text.trim());
        input.setSelection(input.length());
    }

    private void talkDone() {
        talkListening = false;
        talkLocked = false;
        showWaves(false);
        noteDone();
        applyEnabled(); // (kept up only while it listened, it may go now)
    }

    /** Talk mode, or an instruction, ends now: the bubble went away (hidden, dragged onto ✕, locked) while it listened. */
    private void stopTalk() {
        if (talkListening || noteListening) Voice.stopListening(); // (its listener's onEnd ends talk mode)
        if (talkListening || waves != null) talkDone();
    }

    /**
     * The waves show only while the bubble really listens: the recognizer can end without a word to its listener
     * (taken by another app, an error), and then they stayed on screen (issue #71). Checked once a second.
     */
    private final Runnable wavesWatch = new Runnable() {
        @Override
        public void run() {
            if (waves == null) return;
            if (!Voice.listening()) {
                talkDone();
                return;
            }
            root.postDelayed(this, 1000);
        }
    };

    /** The waves' own small window, centred under the bubble's face; touches go through it. */
    private void showWaves(boolean on) {
        if (!on) {
            if (waves != null) {
                waves.setVisibility(View.GONE);
                try {
                    wm.removeView(waves);
                } catch (Exception ignored) {
                }
                waves = null;
            }
            return;
        }
        showWaves(false);
        waves = new VoiceWaves(windowContext);
        waves.setLive(true);
        int w = dp(150), h = dp(44);
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = Math.max(0, Math.min(screen().width() - w, loc[0] + face.getWidth() / 2 - w / 2));
        p.y = loc[1] + face.getHeight() + dp(8);
        wm.addView(waves, p);
        root.removeCallbacks(wavesWatch);
        root.postDelayed(wavesWatch, 1500); // (the recognizer gets a moment to start)
    }

    /** Moves the waves along when the bubble is dragged or snaps to an edge while listening. */
    private void followWaves() {
        if (waves == null) return;
        face.postOnAnimation(() -> {
            if (waves == null) return;
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) waves.getLayoutParams();
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            p.x = Math.max(0, Math.min(screen().width() - p.width, loc[0] + face.getWidth() / 2 - p.width / 2));
            p.y = loc[1] + face.getHeight() + dp(8);
            try {
                wm.updateViewLayout(waves, p);
            } catch (Exception ignored) {
            }
        });
    }

    private void noteStatus(String s) {
        pill.setText(s);
        pill.setVisibility(View.VISIBLE);
    }

    private void noteDone() {
        noteListening = false;
        refreshStatus();
        applyEnabled(); // (dictated over one of Buddy's screens: it stayed up for that)
    }

    /** Talk in the bubble: tap, speak, it sends when you stop. Tap again to send right away. */
    // ------------------------------------------------- Uthe mic by hand

    private TextView langChip;
    /** The model chip's box: while the mic is held, the red mic, the time and the slide hint show in it. */
    private FrameLayout heldBox;
    /** The composer's row of buttons (under the text), and what paints its Send. */
    private View composerRow;
    private Runnable paintSendNow;
    private View attachButton;

    private final ManualMic manualMic = new ManualMic(new ManualMic.Host() {
        @Override
        public android.content.Context context() {
            return svc;
        }

        @Override
        public String draft() {
            return input.getText().toString();
        }

        @Override
        public void setDraft(String text) {
            input.setText(text);
            input.setSelection(input.length());
        }

        @Override
        public android.widget.EditText box() {
            return input;
        }

        @Override
        public void send() {
            Bubble.this.send();
        }

        @Override
        public void showRecording(boolean on, boolean held) {
            if (on && voiceBar.getVisibility() != View.VISIBLE) voiceBar.begin(null);
            if (on && !held) hideKeyboard(); // held, the keyboard stays: it goes only once locked (or on a tap)
            ManualMic.composerHeld(on && held, modelChip, attachButton, langChip);
            // Codex's live button: gone at once while the mic records (no fading, no row moving), back once sent or deleted
            if (live != null) ManualMic.hideAtOnce(live, on, CodexLive.available(svc, sessions.current));
            ManualMic.squash(input, on && held);
            voiceBar.hold(on && held);
            ManualMic.place(voiceBar, composer, composerRow, on, held);
            if (on) paintSendNow.run(); // (Send beside the mic out of sight while it records)
            else {
                micIdle();
                paintSendNow.run();
            }
        }

        @Override
        public VoiceBar bar() {
            return voiceBar;
        }

        @Override
        public void toast(String s) {
            Bubble.this.toast(s);
        }

        @Override
        public boolean micReady() {
            if (Voice.micAllowed(svc)) return true;
            // only an activity can ask for the microphone permission
            Bubble.this.toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            startOnHost(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return false;
        }
    });

    private void paintLang() {
        if (langChip == null) return;
        String[] langs = Prefs.voiceLangs(svc).split(",");
        String cur = Prefs.voiceLang(svc);
        langChip.setText(cur.split("-")[0].toUpperCase(java.util.Locale.ROOT));
        langChip.setContentDescription(svc.getString(R.string.voice_bar_language, Voice.languageName(cur)));
        langChip.setVisibility(langs.length > 1 ? View.VISIBLE : View.GONE);
        if (paintSendNow != null) paintSendNow.run(); // (with something written, Send stands there instead)
    }

    private void nextLanguage() {
        String[] langs = Prefs.voiceLangs(svc).split(",");
        String cur = Prefs.voiceLang(svc);
        int i = java.util.Arrays.asList(langs).indexOf(cur);
        String next = langs[(i + 1) % langs.length];
        Prefs.setVoiceLang(svc, next);
        paintLang();
        toast(Voice.languageName(next));
    }

    private void toggleMic() {
        if (Voice.listening()) {
            Voice.finishListening();
            return;
        }
        if (!Voice.micAllowed(svc)) {
            // only an activity can ask for the microphone permission
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            startOnHost(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return;
        }
        if (typedIn != sessions.current) boxTo(sessions.current); // (picked while the chats list showed)
        final String before = input.getText().toString().trim();
        final Sessions.Session origin = sessions.current; // (what is said goes to the chat it was said in, or nowhere)
        hideKeyboard();
        showVoiceBar(true);
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                voiceBar.setHeard(text);
            }

            @Override
            public void onFinal(String text) {
                if (sessions.current != origin) { // another chat is shown now
                    micIdle();
                    return;
                }
                input.setText(before.isEmpty() ? text : before + " " + text);
                micIdle();
                if (!Voice.takeInterrupted()) send(); // Interrupted, it stays a draft
            }

            @Override
            public void onEnd(String message) {
                micIdle();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                voiceBar.level(level);
            }

            @Override
            public void onStatus(String status) {
                voiceBar.setState(status);
            }
        });
        if (err != null) {
            showVoiceBar(false);
            toast(err);
        }
    }

    private void micIdle() {
        if (voiceBar != null) showVoiceBar(false);
        paintLang();
        mic.setBackground(ManualMic.idleCircle()); // A circle as big as Send's, the theme's colour
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(ManualMic.symbol()));
        paintHint();
    }

    private void stop() {
        // (a chat with a team: its members may work while its own agent doesn't; Stop stops them too)
        if (!Team.working(hub, sessions.current)) toast(svc.getString(R.string.bubble_nothing_running_chat));
        else hub.stop(sessions.current);
    }

    private void newChat(String backend) {
        leftAsker = true;
        hub.create(backend, true, pickDev);
        showingList = false;
        renderCurrent();
    }

    private void deleteChat(Sessions.Session ses) {
        hub.delete(ses);
        renderCurrent();
        if (showingList) renderSessionList();
    }

    /** The chats list or the new-chat picker is showing: no composer, like the app's Chats tab. */
    private void showListMode() {
        listScroll.setVisibility(showingList ? View.VISIBLE : View.GONE);
        scrollFrame.setVisibility(showingList ? View.GONE : View.VISIBLE);
        if (composer != null && voiceBar != null && voiceBar.getVisibility() != View.VISIBLE) {
            composer.setVisibility(showingList ? View.GONE : View.VISIBLE);
        }
        paintStateBox();
        paintLive();
    }

    /** Over the message box, from the chat's state; the state it was drawn for. */
    private LinearLayout stateBox;
    private String stateKey;
    /** The state's scroll view, and the most it may take so the composer fits (see buildPanel). */
    private ScrollView stateScroll;
    private int stateRoom = Integer.MAX_VALUE;

    /**
     * What the chat screen shows over its message box from the chat's state, in its order (ChatCards): a rule's Check
     * again, the card of a run Android cut off, Auto waiting for a free agent, the messages scheduled for later (a tap
     * opens the chat, where the whole message shows). Drawn again only when that state changes; not with the list.
     */
    private void paintStateBox() {
        if (stateBox == null) return;
        Sessions.Session ses = sessions.current;
        boolean recheck = Triggers.canRecheck(svc, ses);
        StringBuilder key = new StringBuilder(ses.id).append('|').append(recheck).append('|').append(ses.interrupted)
                .append('|').append(ses.running).append('|').append(ses.brainName()).append('|').append(ses.autoWaitAt)
                .append('|').append(ses.autoTriedAt).append('|').append(ses.autoWaitAt != 0 && Auto.applies(svc, ses));
        for (Schedules.Later l : ses.later) key.append('|').append(l.id).append('@').append(l.at);
        if (!key.toString().equals(stateKey)) {
            stateKey = key.toString();
            stateBox.removeAllViews();
            if (recheck) stateBox.addView(ChatCards.recheck(svc, ses), ChatCards.recheckParams(svc));
            for (View card : new View[]{ChatCards.interrupted(windowContext, hub, ses), ChatCards.autoWait(windowContext, hub, ses)}) {
                if (card == null) continue;
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                p.bottomMargin = dp(8);
                stateBox.addView(card, p);
            }
            ChatCards.later(svc, ses, stateBox, l -> openChatSheet("later", l.id));
        }
        stateScroll.setVisibility(!showingList && !cardOnly && stateBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    /** "+": pick the agent for a new chat, as in the app's New chat sheet. */
    private boolean picking;

    /** The picker's Linux tools switch: the Settings default each time it opens. */
    private boolean pickDev;

    /** The chip: pick this chat's model and effort (the next message uses them). */
    private boolean pickingModel;

    private void showModelPicker() {
        hideKeyboard();
        showingList = true;
        picking = false;
        pickingModel = true;
        renderSessionList();
        showListMode();
        updateViewing();
        updateHeader();
    }

    private void closePicker() {
        pickingModel = false;
        showingList = false;
        renderCurrent();
        updateHeader();
    }

    private void renderModelPicker() {
        final Sessions.Session ses = sessions.current;
        TextView note = Ui.text(windowContext, svc.getString(R.string.bubble_model_note), 13, Ui.MUTED);
        note.setPaddingRelative(dp(8), dp(4), dp(8), dp(10));
        sessionList.addView(note);
        final NextAgent next = Models.next(ses); // (an agent picked while the chat works: the list is that one's)
        if (!next.agent.equals(ses.backend)) {
            TextView an = Ui.sectionLabel(windowContext, svc.getString(R.string.chat_model_title, Account.nameOf(next.agent)));
            an.setPaddingRelative(dp(8), dp(4), 0, dp(4));
            sessionList.addView(an);
        }
        String[][] efforts = Models.efforts(next);
        if (efforts != null) {
            TextView el = Ui.sectionLabel(windowContext, svc.getString(R.string.bubble_effort));
            el.setPaddingRelative(dp(8), dp(4), 0, dp(2));
            sessionList.addView(el);
            TextView es = Ui.text(windowContext, svc.getString(R.string.bubble_effort_note), 13, Ui.MUTED);
            es.setPaddingRelative(dp(8), 0, dp(8), dp(8));
            sessionList.addView(es);
            LinearLayout seg = Ui.segmented(windowContext, efforts, next.effort, false, v -> {
                hub.pickEffort(ses, v);
                closePicker();
            });
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sp.leftMargin = sp.rightMargin = dp(4);
            sessionList.addView(seg, sp);
        }
        TextView ml = Ui.sectionLabel(windowContext, svc.getString(R.string.bubble_model));
        ml.setPaddingRelative(dp(8), dp(16), 0, dp(4));
        sessionList.addView(ml);
        final boolean auto = Auto.next(svc, ses);
        if (Auto.eligible(svc, ses)) { // Auto (issue #32): its agents are ticked on the chat's own screen
            LinearLayout r = Ui.listRow(windowContext);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(10), dp(8), dp(10));
            r.addView(pickerRadio(auto), new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout t = new LinearLayout(windowContext);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(windowContext);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(Ui.title(windowContext, svc.getString(R.string.auto_name), 15));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.setMarginStart(dp(8));
            tr.addView(Ui.freeTag(windowContext), tp);
            t.addView(tr);
            t.addView(Ui.text(windowContext, svc.getString(R.string.auto_row_help), 13, Ui.MUTED));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.setOnClickListener(v -> {
                if (!auto) {
                    if (!Auto.anyReady(svc)) {
                        android.widget.Toast.makeText(svc, R.string.auto_none_set_up, android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    hub.setAuto(ses, true);
                }
                closePicker();
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        Models.refresh(svc, () -> { // a service's list changed meanwhile: the picker again, with it
            if (pickingModel) renderSessionList();
        });
        java.util.List<String[]> options = Models.options(next.agent, true);
        Ui.Rows rows = new Ui.Rows(windowContext, sessionList, options.size(), 0);
        for (final String[] o : options) {
            if (o[0] == null) { // a service's models
                TextView sl = Ui.sectionLabel(windowContext, o[1]);
                sl.setPaddingRelative(dp(8), dp(14), 0, dp(2));
                rows.head(sl);
                continue;
            }
            boolean on = !auto && o[0].equals(next.model);
            rows.add(Ui.modelKey(o), on, () -> {
            LinearLayout r = Ui.listRow(windowContext);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(10), dp(8), dp(10));
            r.addView(pickerRadio(on), new LinearLayout.LayoutParams(dp(22), dp(22)));
            LinearLayout t = new LinearLayout(windowContext);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            t.addView(Ui.title(windowContext, o[1], 15));
            t.addView(Ui.single(Ui.monoText(windowContext, Models.detail(next.agent, o[0], Models.defaultHint(next)), 12, Ui.MUTED)));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.setOnClickListener(v -> {
                if (auto || !o[0].equals(next.model)) hub.pickModel(ses, o[0]); // (picked by hand: Auto is off)
                closePicker();
            });
            return r;
            });
        }
        rows.done();
    }

    /** A picker row's round mark, filled when it is the chat's. */
    private View pickerRadio(boolean on) {
        FrameLayout radio = new FrameLayout(windowContext);
        radio.setBackground(rounded(0x00000000, 11, on ? Ui.ACCENT : Ui.MUTED, 2));
        if (on) {
            View in = new View(windowContext);
            in.setBackground(Ui.oval(Ui.ACCENT));
            radio.addView(in, new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER));
        }
        return radio;
    }

    /** The list of agents for a new chat; with one agent set up, the chat itself (issue #106) unless the list is asked for;
     *  with several, the user's choice skips the list for the default agent (#141), the list a long press away. */
    private void showNewChat(boolean list) {
        hideKeyboard();
        String only = list ? null : SetupState.onlyReady(svc);
        if (only != null) {
            pickDev = Prefs.devMode(svc);
            picking = pickingModel = false;
            newChat(only);
            updateViewing();
            updateHeader();
            return;
        }
        if (!list && Prefs.newChatDefaultAgent(svc) && SetupState.signedIn(svc, Prefs.backend(svc))) {
            pickDev = Prefs.devMode(svc);
            picking = pickingModel = false;
            newChat(Prefs.backend(svc));
            updateViewing();
            updateHeader();
            return;
        }
        showingList = true;
        pickingModel = false;
        picking = true;
        pickDev = Prefs.devMode(svc);
        renderSessionList();
        showListMode();
        updateViewing();
        updateHeader();
    }

    // ------------------------------------------------------------ sessions

    private void toggleSessionList() {
        boolean list = !showingList || picking || pickingModel;
        if (!list && typedIn != sessions.current) boxTo(sessions.current); // (picked in the app: before the list goes, see boxTo)
        showingList = list;
        picking = false;
        pickingModel = false;
        if (showingList) {
            hideKeyboard();
            renderSessionList();
        }
        showListMode();
        updateViewing();
        updateHeader();
    }

    private void renderSessionList() {
        sessionList.removeAllViews();
        if (pickingModel) {
            renderModelPicker();
            return;
        }
        if (picking) {
            renderNewChat();
            return;
        }
        // the Chats tab's order: working, pinned, then recent ones (only 30 of those: there's no limit on chats). A
        // chat a card waits in that isn't listed goes on top, as the panel has no Waiting section.
        MainActivity.ChatLists lists = new MainActivity.ChatLists(sessions, this);
        java.util.List<Sessions.Session> list = new java.util.ArrayList<>(lists.working);
        list.addAll(lists.pinned);
        list.addAll(lists.recent.subList(0, Math.min(30, lists.recent.size())));
        java.util.List<Sessions.Session> waiting = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) if (s.parent.isEmpty() && waitingIn(s) && !list.contains(s)) waiting.add(s);
        list.addAll(0, waiting);
        for (final Sessions.Session ses : list) sessionList.addView(chatRow(ses), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    /** A chat as the app's Chats tab shows it: agent tile, then the tab's own row text (MainActivity.chatColumn). */
    private View chatRow(final Sessions.Session ses) {
        LinearLayout r = Ui.listRow(windowContext);
        r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
        r.addView(Ui.agentTile(windowContext, ses.backend));
        r.addView(MainActivity.chatColumn(windowContext, ses, this), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.setOnClickListener(v -> {
            leftAsker = ses != cardChat;
            hub.select(ses);
            showingList = false;
            renderCurrent();
        });
        // long-press to delete, as in the app (asked right in the row: the bubble can't show a dialog)
        r.setOnLongClickListener(v -> {
            vibrate(20);
            r.removeAllViews();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(Ui.text(windowContext, svc.getString(R.string.bubble_delete_chat), 15, Ui.TEXT), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button cancel = actionButton(svc.getString(android.R.string.cancel), Ui.CARD);
            cancel.setOnClickListener(x -> renderSessionList());
            r.addView(cancel);
            Button del = actionButton(svc.getString(R.string.bubble_delete), Ui.ERR_SOFT);
            del.setTextColor(Ui.ERR);
            del.setOnClickListener(x -> deleteChat(ses));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.setMarginStart(dp(8));
            r.addView(del, dlp);
            r.setOnClickListener(null);
            r.setOnLongClickListener(null);
            return true;
        });
        return r;
    }

    /** The agents for a new chat, like the app's New chat sheet (the ones not set up open their setup). */
    private void renderNewChat() {
        TextView h = Ui.title(windowContext, svc.getString(R.string.bubble_new_chat), 18);
        h.setPaddingRelative(dp(8), dp(8), 0, dp(8));
        sessionList.addView(h);
        LinearLayout sw = Ui.switchRow(windowContext, svc.getString(R.string.chat_linux_tools),
                svc.getString(R.string.chat_linux_tools_info), pickDev, on -> pickDev = on);
        sw.setPaddingRelative(dp(8), dp(4), dp(8), dp(12));
        sessionList.addView(sw, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        final String autoAgent = Auto.firstAgent(svc);
        if (autoAgent != null) { // Auto (issue #32): free agents, one after the other
            LinearLayout r = Ui.listRow(windowContext);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
            r.addView(Ui.iconTile(windowContext, R.drawable.ms_auto_awesome));
            LinearLayout t = new LinearLayout(windowContext);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(windowContext);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(Ui.title(windowContext, svc.getString(R.string.auto_name), 15));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tp.setMarginStart(dp(8));
            tr.addView(Ui.freeTag(windowContext), tp);
            t.addView(tr);
            t.addView(Ui.text(windowContext, svc.getString(R.string.auto_new_chat_sub), 13, Ui.MUTED));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.icon(windowContext, R.drawable.ms_chevron_right, Ui.MUTED, 22));
            r.setOnClickListener(v -> {
                picking = false;
                newChat(autoAgent);
                hub.setAuto(sessions.current, true);
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        String def = Prefs.backend(svc);
        for (Account acc : Account.ALL) {
            boolean ready = SetupState.signedIn(svc, acc.agent);
            LinearLayout r = Ui.listRow(windowContext);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
            if (!ready) r.setAlpha(0.45f);
            r.addView(Ui.agentTile(windowContext, acc.agent));
            LinearLayout t = new LinearLayout(windowContext);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(windowContext);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(Ui.title(windowContext, acc.name(), 15));
            if (acc.agent.equals(def)) {
                TextView tag = Ui.monoText(windowContext, svc.getString(R.string.bubble_agent_default), 11, Ui.ACCENT_TEXT);
                tag.setPaddingRelative(dp(6), dp(1), dp(6), dp(1));
                tag.setBackground(rounded(Ui.ACCENT_SOFT, 6, 0, 0));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(Ui.freeTag(windowContext), tp);
            }
            t.addView(tr);
            t.addView(Ui.text(windowContext, ready ? acc.tagline() : svc.getString(SetupState.installed(svc, acc.agent)
                    ? R.string.bubble_agent_not_signed_in : R.string.bubble_agent_not_installed), 13, Ui.MUTED));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.icon(windowContext, R.drawable.ms_chevron_right, Ui.MUTED, 22));
            r.setOnClickListener(v -> {
                picking = false;
                if (ready) {
                    newChat(acc.agent);
                } else {
                    collapse();
                    startOnHost(new android.content.Intent(svc, SignInActivity.class).putExtra("agent", acc.agent)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    /**
     * Show the current chat's history in the panel. Another chat shows from its end; the same one drawn again (a note
     * taken back, a step that never came) keeps the place the user was reading at, as on the chat screen.
     */
    private void renderCurrent() {
        if (!showingList) picking = pickingModel = false;
        showListMode();
        final Sessions.Session drawn = renderedFor;
        final int y = scroll.getScrollY();
        messages.removeAllViews();
        closeMessageMenu();
        turns.clear();
        final Sessions.Session ses = sessions.current;
        boxTo(ses);
        renderedFor = ses;
        removalsDrawn = ses.removals;
        thinkingDrawn = Prefs.thinkingOpen(svc);
        emptyHint = null;
        if (ses.messages.isEmpty()) { // (the chat screen's words, Linux tools or not: see updateHeader)
            TextView hint = Ui.text(windowContext, ChatActivity.emptyHint(svc, ses), 14, Ui.MUTED);
            hint.setGravity(Gravity.CENTER);
            hint.setPaddingRelative(dp(24), dp(32), dp(24), 0);
            emptyHint = hint; // removed by the first message
            messages.addView(hint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        // the latest ones; a long chat's earlier ones come a page at a time, as on the chat screen (another chat shows
        // from its latest page)
        if (drawn != ses) shownBack = Sessions.PAGE;
        int from = Math.max(0, ses.messages.size() - shownBack);
        View top = ChatActivity.earlierRows(svc, hub, ses, from, messages, this::showEarlier, n -> loadedEarlier(ses, n));
        earlier = from > 0 ? top : null;
        for (Sessions.Msg m : new java.util.ArrayList<>(ses.messages.subList(from, ses.messages.size()))) showMessage(m);
        syncTurns(); // (a run that is over: its turns fold)
        paintHint();
        updateViewing();
        refreshStatus();
        if (drawn != ses || pinned) scrollToEnd();
        else scroll.post(() -> scroll.scrollTo(0, y));
    }

    /**
     * The message box is this chat's now: one the user opened, or the same one drawn again. Its words come along or
     * stay (see Drafts). Words being dictated belong to the chat they were begun in: another chat shown ends that (the
     * mic's own recording keeps what it has in the box; the panel's and talk's check their chat when they end). Under the
     * chats list, where another chat was picked in the app, the user didn't take them along: a dictation's words stay.
     */
    private void boxTo(Sessions.Session ses) {
        Sessions.Session before = typedIn;
        boolean other = before != null && before != ses, stay = false;
        if (other) {
            stay = showingList && manualMic.active() && sessions.find(before.id) == before;
            if (manualMic.active()) manualMic.close();
            // a change being typed goes on answering its card; a half-typed answer stays with the chat that asks
            if (changing && !drafts.lent()) fillBox(drafts.lend(cardKey(), boxWords()));
            stay |= pendingConfirm != null && asking && before == cardChat;
        }
        typedIn = ses;
        fillBox(drafts.show(ses.id, other && before.incognito, stay, boxWords()));
    }

    /**
     * A card shows the chat that asks (or, home, the chat it took the panel from comes back): the words in the box stay
     * with the chat they are in.
     */
    private void cardMovesBox(Sessions.Session to, boolean home) {
        boolean mic = manualMic.active();
        if (mic) manualMic.close(); // (the words said so far are in the box)
        typedIn = to;
        fillBox(home ? drafts.back(to.id, boxWords()) : drafts.card(to.id, mic, boxWords()));
    }

    /**
     * The box answers a card that isn't the shown chat's (one from outside Buddy, or another chat opened by hand
     * meanwhile): that chat's own words are put away as long as it does, and come back after it.
     */
    private void lendBox() {
        boolean lend = pendingConfirm != null && cardChat != boxChat() && (changing || asking && cardChat == null);
        root.removeCallbacks(lendLater);
        if (lend && !drafts.lent() && manualMic.listensNow()) { // that chat's last words come first, as in wordsComing
            long now = SystemClock.elapsedRealtime();
            if (lendBy == 0) lendBy = now + WORDS_MS;
            if (now < lendBy) {
                manualMic.interrupt(); // (each time: Resume may have been tapped meanwhile)
                root.postDelayed(lendLater, 300);
                return;
            }
        }
        lendBy = 0;
        if (lend == drafts.lent()) return;
        if (manualMic.active()) {
            manualMic.close(); // (the words said so far are in the box)
            if (cardOnly) { // (closing the mic's bar brings the message box back, which a card on its own hides)
                beforeCardOnly.put(voiceBar, View.GONE);
                composer.setVisibility(View.GONE);
            }
        }
        fillBox(lend ? drafts.lend(cardKey(), boxWords()) : drafts.giveBack(boxWords()));
    }

    /** Until when the box waits for a dictation's last words before it answers a card (0: it doesn't wait). */
    private long lendBy;
    private final Runnable lendLater = this::lendAgain;

    private void lendAgain() {
        lendBox();
        if (changing) typeChange();
        else paintHint();
    }

    private Drafts.Words boxWords() {
        return new Drafts.Words(input.getText().toString(), quoting.get());
    }

    private void fillBox(Drafts.Words w) {
        if (!w.text.equals(input.getText().toString())) {
            input.setText(w.text);
            input.setSelection(input.length());
        }
        if (!java.util.Objects.equals(w.quote, quoting.get())) quoting.set(w.quote);
    }

    /** What the shown card's half-typed answer waits under: the chat that asks, or a card from outside itself. */
    private String cardKey() {
        return cardChat != null ? cardChat.id : outsideKey(shownCard);
    }

    private static String outsideKey(Card c) {
        return "card " + c.id;
    }

    /** Words wait for this chat as long as it isn't deleted, and for a card from outside as long as it waits. */
    private boolean draftsKeep(String key) {
        if (pendingConfirm != null && key.equals(outsideKey(shownCard))) return true;
        for (Card c : queued) if (key.equals(outsideKey(c))) return true;
        return sessions.find(key) != null;
    }

    /** How far back the chat is shown: this many of its latest messages (more with each "Show earlier messages"). */
    private int shownBack = Sessions.PAGE;
    /** "Show earlier messages" over the chat, while there are more. */
    private View earlier;

    /** The page before the messages shown, drawn over them where the user reads, as on the chat screen. */
    private void showEarlier() {
        final int height = messages.getHeight(), y = scroll.getScrollY();
        shownBack += Sessions.PAGE;
        pinned = false; // (drawn from its end, the oldest would go again)
        renderCurrent();
        // stay on the message that was at the top: the earlier ones grow above it
        messages.post(() -> scroll.scrollTo(0, y + messages.getHeight() - height));
    }

    /** A chat's start brought back from its agent's record (n messages): drawn again from its end. */
    private void loadedEarlier(Sessions.Session ses, int n) {
        if (n == 0) Toast.makeText(svc, R.string.chat_earlier_none, Toast.LENGTH_SHORT).show();
        if (ses != renderedFor) return; // (another chat shows now: it comes when that one does)
        renderCurrent(); // (under the chats list too: the chat is as it is now when the user goes back to it)
        scrollToEnd();
    }

    private Sessions.Session renderedFor;
    /** What an empty chat says, until its first message (see renderCurrent). */
    private TextView emptyHint;
    /** The chat the message box is for, and the words that wait for the chat they were written in (in memory only). */
    private Sessions.Session typedIn;
    private final Drafts drafts = new Drafts(this::draftsKeep);
    /** The shown chat's removals when it was drawn (Session.removals). */
    private int removalsDrawn;
    /** "Show thinking in full" as the chat was drawn: see expand. */
    private boolean thinkingDrawn;

    /**
     * Tell the hub which chat the open panel is showing, so its replies aren't marked unread. A chat shown starts its
     * agent if that takes a while, as the chat screen does when it opens (Account.warm: only Hermes, once a minute).
     */
    private void updateViewing() {
        Sessions.Session now = expanded && !showingList ? sessions.current : null;
        if (now == viewingSes) return;
        if (viewingSes != null) hub.setViewing(viewingSes, false);
        viewingSes = now;
        if (now == null) return;
        hub.setViewing(now, true);
        Account.HERMES.warm(svc, now.backend);
    }

    private void updateHeader() {
        Sessions.Session ses = sessions.current;
        if (!expanded) { // painted as the panel opens (some of it reads files, Auto's routes, the rules)
            paintStrip(); // (what the engine's card kept from a run ends with it)
            return;
        }
        if (speakerIcon != null) { // (it can change on the chat screen too)
            boolean speak = Prefs.speakReplies(svc);
            speakerIcon.setImageResource(speak ? R.drawable.ms_volume_up : R.drawable.ms_volume_off);
            speakerIcon.setImageTintList(android.content.res.ColorStateList.valueOf(speak ? Ui.ACCENT : Ui.MUTED));
        }
        header.setText(pickingModel ? svc.getString(R.string.bubble_model_effort_title)
                : picking ? svc.getString(R.string.bubble_new_chat)
                : showingList ? svc.getString(R.string.bubble_chats_title) : ses.label());
        subtitle.setText(Models.chip(ses));
        modelChip.setVisibility(showingList ? View.GONE : View.VISIBLE);
        renderHelpers(showingList ? null : ses);
        if (emptyHint != null && renderedFor == ses) emptyHint.setText(ChatActivity.emptyHint(svc, ses));
        linuxTag.setVisibility(showingList ? View.GONE : View.VISIBLE);
        Ui.paintLinuxChip(windowContext, linuxTag, ses.dev);
        fitChips();
        bgChip.setVisibility(!showingList && Linux.installed(svc) ? View.VISIBLE : View.GONE);
        approvals.setVisibility(!showingList && hub.approvalsEditable(ses) ? View.VISIBLE : View.GONE);
        Ui.paintApprovals(windowContext, approvals, ses.approvals);
        paintBackgroundChip();
        checkBackground(false);
        paintStrip();
        paintStateBox();
        paintHint(); // (a run starting or ending, a card coming or going)
    }

    /** Linux tools in words beside the background chip where the header has the room, else its icon alone. */
    private void fitChips() {
        View words = linuxTag.getChildAt(1);
        words.setVisibility(View.VISIBLE);
        linuxTag.measure(0, 0);
        boolean heads = heads();
        // (what the panel's own edges, its header's icons and the background chip leave)
        int room = usable().width() - 2 * panelSide() - dp(24 + 8 + (heads ? 2 : 4) * 40 + 45);
        if (linuxTag.getMeasuredWidth() > room) words.setVisibility(View.GONE);
        linuxTag.setContentDescription(svc.getString(R.string.chat_linux_tools));
    }

    /**
     * The message box's hint as the chat screen's (ChatActivity.inputHint); while a question waits, Send answers it
     * here (see send), so the box says so.
     */
    private void paintHint() {
        if (input == null) return;
        String hint = answering() ? svc.getString(asking ? R.string.card_answer_hint : R.string.card_change_hint)
                : ChatActivity.inputHint(svc, boxChat());
        if (!android.text.TextUtils.equals(hint, input.getHint())) input.setHint(hint);
    }

    /**
     * The running strip, as the chat screen's line says it (WorkLine): only for this chat's own run or its team's
     * members at work (an agent driving the phone for another chat has the pill, the ring and the hold menu's Stop).
     * While a model on this phone works for the chat, the engine's card as the chat screen has it (EngineUi.ChatCard).
     * Painted again each second while the panel shows it, a few times a second while a model on this phone works.
     */
    private void paintStrip() {
        root.removeCallbacks(stripTick);
        Sessions.Session ses = sessions.current;
        Sessions.Session busy = WorkLine.busyMember(hub, ses);
        if (!expanded && EngineUi.ChatCard.reads(ses, busy)) return; // (painted as the panel opens: see expand)
        boolean working = !showingList && (ses.running || busy != null);
        nextBtn.setVisibility(WorkLine.showsNext(ses, busy) ? View.VISIBLE : View.GONE);
        // (each time, the list's too: what the card kept from a run ends with it, as on the chat screen; the line
        // stays while Next shows)
        boolean live = engineCard.paint(ses, busy, nextBtn.getVisibility() == View.VISIBLE, pendingChat() == ses);
        if (!working || cardOnly) {
            engineCard.view.setVisibility(View.GONE);
            live = false;
        }
        if (working && expanded && !live) { // (read only while the panel shows them: the engine's are from its log)
            java.util.List<Sessions.Session> crew = WorkLine.crew(hub, ses);
            WorkLine.say(svc, hub, ses, WorkLine.line(svc, ses, busy), WorkLine.timed(ses, busy), crew, strip);
            strip.stop.setText(svc.getString(WorkLine.stopLabel(crew)));
        }
        strip.setVisibility(working && !live ? View.VISIBLE : View.GONE);
        // (from the run's start, not once the engine is busy: a model on this phone loading comes first)
        if (working && stripShows()) root.postDelayed(stripTick, Math.min(1000, WorkLine.tickMs(ses)));
    }

    /** The strip is in sight: the panel open with the chat (not the card on its own), the bubble not hidden. */
    private boolean stripShows() {
        return expanded && !cardOnly && !locked && root.getVisibility() == View.VISIBLE;
    }

    /** Open this chat in the app (with what's typed so far); attach: straight to the attachment sheet. */
    private void openInApp(boolean attach) {
        openInApp(attach, null);
    }

    /** files: attachments already in Buddy's storage (pasted images), to go with the draft. */
    private void openInApp(boolean attach, java.util.ArrayList<String> files) {
        openInApp(attach, files, -1);
    }

    /** step: the message whose step opens on the whole screen there (its place in the chat), or -1. */
    private void openInApp(boolean attach, java.util.ArrayList<String> files, int step) {
        // an incognito chat's change or answer, being typed with another chat shown, stays in the box for its card
        boolean stays = drafts.lent() && cardChat != null && cardChat.incognito && cardChat != sessions.current;
        String draft = stays ? "" : quoting.around(input.getText().toString()); // (a quote goes along, as it would be sent)
        android.content.Intent i = new android.content.Intent(svc, ChatActivity.class)
                .putExtra("id", sessions.current.id)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!draft.trim().isEmpty()) i.putExtra("draft", draft);
        if (attach) i.putExtra("attach", true);
        if (files != null) i.putStringArrayListExtra("files", files);
        if (step >= 0) i.putExtra("step", step);
        if (!stays) {
            input.setText("");
            quoting.set(null);
        }
        collapse();
        startOnHost(i);
    }

    // ------------------------------------------------------- hub listener

    @Override
    public void onChatsChanged() {
        assistReplyCheck();
        if (expanded) showAsker();
        // Under the chats list the chat is drawn once that closes, but an incognito chat's words leave the box as soon as
        // another chat is picked: "Open in app" works over the list too, and would hand them to that one.
        if (showingList && typedIn != null && typedIn != sessions.current && typedIn.incognito) {
            boxTo(sessions.current);
            if (!cardOnly) showListMode(); // (the mic's bar gone, the message box came back under the list)
        }
        // (the message box can be another chat's than the one drawn: a card gave it back while the list showed; or
        // messages left the chat shown: a note taken back, a step that never came)
        if ((renderedFor != sessions.current || typedIn != sessions.current) && !showingList
                || renderedFor != null && renderedFor.removals != removalsDrawn && !showingList) {
            renderCurrent();
            return;
        }
        paintLive();
        refreshStatus();
        // (a step's result, picture or cross come after its row; the turn folds once the run is over: while the
        // chats list shows too, so the chat is as it is when the user goes back to it)
        syncTurns();
        if (showingList) renderSessionList();
        else if (expanded && renderedFor != null && !drafts.lent()) restoreUnsent(renderedFor); // (not into a card's answer)
    }

    /** Notes the user added before pressing Stop go back into the message box, to send or delete. */
    private void restoreUnsent(Sessions.Session ses) {
        if (ses.running) return;
        String text = hub.takeUnsent(ses);
        if (text == null) return;
        String now = input.getText().toString();
        input.setText(now.trim().isEmpty() ? text : now + "\n" + text);
        input.setSelection(input.length());
    }

    /** The chat's earlier messages changed (an edit cut them, issue #44): drawn anew on the next change, not added to. */
    void redrawLater(Sessions.Session ses) {
        if (renderedFor == ses) renderedFor = null;
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        if (ses == sessions.current && renderedFor == ses) showMessage(msg);
        if (msg.kind == Kind.BUDDY && !(expanded && ses == sessions.current && !showingList)) vibrate(30);
    }

    /** The approval being asked right now (shown inline in the chat screen too), or null. */
    Card currentCard() {
        return pendingConfirm == null ? null : shownCard;
    }

    String pendingConfirmText() {
        return pendingConfirm == null ? null : confirmText.getText().toString();
    }

    /** The answers of the question being asked right now, or null when it's an approval (or nothing). */
    java.util.List<String> pendingOptions() {
        return pendingConfirm != null && asking ? askOptions : null;
    }

    /** An answer picked on the chat screen's inline question card. */
    void pickFromApp(String option) {
        if (pendingConfirm != null && asking) answerOption(option);
    }

    /** Answer from the chat screen's inline approval card. */
    void answerFromApp(boolean approved) {
        if (pendingConfirm != null) answerConfirm(approved);
    }

    /** "Change" from the chat screen's inline approval card. */
    void changeFromApp(String change) {
        if (pendingConfirm != null) answerChange(change);
    }

    /** The user tapped Change: the composer (typing or the mic) now answers the card with what to change. */
    private boolean changing;

    private void startChange() {
        if (pendingConfirm == null) return;
        stopCountdown();
        changing = true;
        lendBox();
        // the answer buttons make the card too tall to leave the text field above the keyboard
        confirmOptions.setVisibility(View.GONE);
        confirmOwn.setVisibility(View.GONE);
        paintChange();
        confirmCard.requestLayout();
        typeChange();
    }

    /** The message box is ready for the change, or for the user's own answer. */
    private void typeChange() {
        if (!answering()) return; // (not yet: the words being dictated in it are still coming, see lendBox)
        // a card on its own has no message box showing: the answer is typed there, so it comes back under the card
        if (cardOnly && composer != null) composer.setVisibility(View.VISIBLE);
        paintHint();
        if (!expanded) return; // (closed while it waited)
        input.requestLayout(); // (it may have had no size, see gives: Android gives such a view no focus)
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
            imm.showSoftInput(input, 0);
        }, 150);
    }

    private void endChange() {
        changing = false;
        lendBox();
        if (cardOnly && composer != null) composer.setVisibility(View.GONE);
        paintHint();
        hideKeyboard();
        if (asking) {
            confirmOptions.setVisibility(View.VISIBLE);
            confirmOwn.setVisibility(View.VISIBLE);
        }
        paintChange();
        confirmCard.requestLayout();
    }

    private void answerChange(String change) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cb != null) shownCard.note(svc, cardChat, false, change, false);
        if (cb != null) cb.onAnswer(false, change);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    /** A card's label when it comes from outside Buddy: from the computer it names, or from another session. */
    private String otherLabel(String label) {
        String from = shownCard == null ? null : shownCard.from;
        return from != null ? svc.getString(R.string.card_label_from, label, from.toUpperCase(java.util.Locale.ROOT))
                : svc.getString(R.string.card_label_other_session, label);
    }

    /** A card from a session (key: an outside one, or null; from: the computer that asks), unless it was just stopped. */
    void showFrom(Card c, String key, String from) {
        c.key = key;
        c.from = from;
        if (key != null && OutsideSessions.outsideStopped(key) != null) { // stopped while this card was on its way
            c.cb.onAnswer(false, null);
            return;
        }
        showCard(c);
    }

    boolean ownsNotices() {
        return true; // (shown over any app, so its card's notification is only for the locked phone)
    }

    /** The service disconnected. The same calls are still waiting in the core. */
    void moveTo(Cards next) {
        root.removeCallbacks(wordsWait);
        wordsBy = 0;
        if (pendingConfirm != null) { // (else the queued ones were waiting for the user's last words, see wordsComing)
            pendingConfirm = null;
            if (countdownEnd == 0) shownCard.countdown = 0;
            endCountdown();
            next.showFrom(shownCard, shownCard.key, shownCard.from);
        }
        for (Card c : queued) next.showFrom(c, c.key, c.from);
        queued.clear();
    }

    void denyFrom(String key) {
        for (Card c : new java.util.ArrayList<>(queued)) {
            if (!key.equals(c.key)) continue;
            queued.remove(c);
            c.cb.onAnswer(false, null);
        }
        paintCardLabel();
        if (shownCard != null && key.equals(shownCard.key) && pendingConfirm == shownCard.cb) {
            ConfirmCallback cb = shownCard.cb;
            cancelConfirm(cb);
            cb.onAnswer(false, null);
        }
        hub.changed();
    }

    // ------------------------------------------------------------ countdown

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (pendingConfirm == null || countdownEnd == 0) return;
            long left = countdownEnd - SystemClock.elapsedRealtime();
            if (left <= 0) {
                autoApprove();
                return;
            }
            countdownRow.show(left, countdownLength);
            // a handler, not an animator: animations turned off in the phone's settings would end it at once
            root.postDelayed(this, 50);
        }
    };

    private void startCountdown(Card card) {
        countdownLength = card.countdown * 1000L;
        countdownEnd = card.startCountdown();
        setCardLabel(svc.getString(R.string.card_label_countdown));
        countdownRow.setVisibility(View.VISIBLE);
        root.removeCallbacks(countdownTick);
        countdownTick.run();
        hub.changed(); // the chat screen's card shows it too
    }

    /** The user stopped the countdown (Wait for me, a tap on its row, or Change): the card now waits for them like any other. */
    void stopCountdown() {
        if (countdownEnd == 0) return;
        shownCard.countdown = 0;
        endCountdown();
        setCardLabel(cardChat == null ? otherLabel(svc.getString(R.string.card_label_approval))
                : svc.getString(R.string.card_label_approval));
        if (cardChat != null) hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_countdown_stopped));
        hub.changed();
    }

    private void endCountdown() {
        countdownEnd = 0;
        root.removeCallbacks(countdownTick);
        countdownRow.setVisibility(View.GONE);
    }

    /** When the card's countdown ends (elapsedRealtime ms) and its length, or {0, 0} without one (for the chat screen). */
    long[] countdown() {
        return pendingConfirm == null || countdownEnd == 0 ? new long[]{0, 0} : new long[]{countdownEnd, countdownLength};
    }

    private void autoApprove() {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cb != null) shownCard.note(svc, cardChat, true, null, true);
        if (cb != null) cb.onAutoApproved();
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    /** The waiting card has a step for the user to do on the screen first (see askQuestion). */
    private boolean handsOn;

    /** The Buddy chat the waiting card belongs to, or null when it comes from another session (a terminal…). */
    private Sessions.Session cardChat;

    /** The chat the waiting card belongs to (null: none, or another session). */
    Sessions.Session pendingChat() {
        return pendingConfirm == null ? null : cardChat;
    }

    /** The panel shows the waiting card alone (one from another session): no chat, list, header or message box. */
    private boolean cardOnly;
    private View cardHide;
    private final java.util.Map<View, Integer> beforeCardOnly = new java.util.HashMap<>();

    private void cardOnly(boolean on) {
        if (on == cardOnly) return;
        cardOnly = on;
        if (cardHide != null) cardHide.setVisibility(on ? View.VISIBLE : View.GONE);
        for (int i = 0; i < panel.getChildCount(); i++) {
            View v = panel.getChildAt(i);
            if (v == confirmCard) continue;
            if (on) {
                beforeCardOnly.put(v, v.getVisibility());
                v.setVisibility(View.GONE);
            } else {
                Integer was = beforeCardOnly.get(v);
                if (was != null) v.setVisibility(was);
            }
        }
        if (!on) {
            beforeCardOnly.clear();
            showListMode(); // the chat or the list, as it is now
            paintStrip();
        } else root.removeCallbacks(stripTick);
        if (expanded) {
            applyExpandedParams();
            wm.updateViewLayout(root, lp);
            if (!on) fitPanelHeight();
        }
    }

    /** Shows the card, or queues it while another one waits for the user (or it waits for words being dictated). */
    private void showCard(Card card) {
        if (pendingConfirm != null || !queued.isEmpty() || wordsComing(card)) {
            queued.add(card);
            card.noticed = Triggers.locked(svc);
            paintCardLabel();
            hub.changed();
            return;
        }
        present(card);
    }

    /** How long a card waits at most for the words being dictated in another chat, and until when (0: none waits). */
    private static final long WORDS_MS = 10_000;
    private long wordsBy;
    private final Runnable wordsWait = this::showNext;

    /**
     * The panel's mic is on in another chat than this card's (null: than the one that comes back after the last card).
     * Closing it would lose the words that aren't written yet, all of them with an engine that shows none while it
     * listens. So it is paused, and showNext looks again until they are in the box, for WORDS_MS at most.
     */
    private boolean wordsComing(Card card) {
        boolean leaves = card == null ? drafts.leadsBack() : typedIn == null || !typedIn.id.equals(card.chat);
        // the assistant button's listening in the panel (toggleMic) is not the mic's, but its words are the chat's too
        boolean handsFree = !manualMic.active() && voiceBar.getVisibility() == View.VISIBLE && Voice.listening();
        long now = SystemClock.elapsedRealtime();
        if (!leaves || !manualMic.listensNow() && !handsFree || wordsBy != 0 && now >= wordsBy) {
            wordsBy = 0;
            return false;
        }
        if (wordsBy == 0) {
            wordsBy = now + WORDS_MS;
            if (handsFree) Voice.interruptListening(); // (its words stay in the box, not sent)
        }
        manualMic.interrupt(); // (each time: Resume may have been tapped meanwhile)
        root.removeCallbacks(wordsWait);
        root.postDelayed(wordsWait, 300);
        return true;
    }

    /**
     * A card comes: a chat picked while the chats list showed isn't drawn yet, and gets the message box now. Not when the
     * box is still the asking chat's: that one shows again, with its words and its mic's bar as they are.
     */
    private void boxFor(Card card) {
        if (typedIn != sessions.current && (typedIn == null || !typedIn.id.equals(card.chat))) boxTo(sessions.current);
    }

    /** The card is up now: none waits before it, and no words are awaited (see showCard and showNext). */
    private void present(Card card) {
        wordsBy = 0;
        leftAsker = false;
        shownCard = card;
        String chat = card.chat;
        java.util.List<String> options = card.options;
        boolean open = card.open;
        endCountdown();
        if (changing) endChange();
        boxFor(card);
        pendingConfirm = card.cb;
        handsOn = !open;
        cardChat = chat == null ? null : sessions.find(chat);
        if (cardChat != null && cardChat != sessions.current) { // show the chat that's asking
            if (typedIn != cardChat) cardMovesBox(cardChat, false);
            sessions.select(cardChat);
            if (showingList) renderedFor = null; // (the chat under the list can be this one: drawn all the same, the list goes)
            showingList = false;
        }
        // a card from another session (a terminal, Remote Control) belongs to no chat: it shows on its own, not under
        // the messages of whichever chat was open last, where it read as that chat's
        cardOnly(chat == null && open);
        asking = options != null;
        askOptions = options;
        lendBox();
        String label = svc.getString(asking ? R.string.card_label_question : R.string.card_label_approval);
        setCardLabel(cardChat == null ? otherLabel(label) : label);
        fillCard();
        refreshStatus();
        vibrate(60);
        if (!open) collapse(); // the screen stays free for the step; the pill asks
        // in the chat's own screen the card shows there, with the same buttons: no panel popping up over it (#41)
        else if (!hub.onScreen(cardChat) && !(MainActivity.shown && cardChat != null && Prefs.bubbleHideInApp(svc)
                && Prefs.hadReply(svc))) expand(); // (the chat list shows it too: issue #73)
        // on the lock screen the card waits out of sight (a notification says so): approving needs the phone unlocked
        applyEnabled();
        if (card.countdown > 0) startCountdown(card);
        hub.changed();
        speakCard(card);
    }

    /** The card as it is asked, into its views: when it comes, and into the new panel after the look changed. */
    private void fillCard() {
        confirmOptions.removeAllViews();
        if (asking) for (String o : askOptions) confirmOptions.addView(optionButton(o, false, v -> answerOption(o)));
        layoutOptions();
        confirmOptions.setVisibility(asking && !changing ? View.VISIBLE : View.GONE);
        confirmOwn.setVisibility(asking && !changing ? View.VISIBLE : View.GONE);
        // a question only needs Skip in the bottom row
        confirmDeny.setText(asking ? R.string.chat_skip : R.string.card_deny);
        confirmDeny.setTextColor(asking ? Ui.TEXT : Ui.ERR);
        confirmDeny.setBackground(rounded(asking ? Ui.CARD2 : Ui.ERR_SOFT, 14, 0, 0));
        confirmDeny.setVisibility(asking && shownCard.noSkip ? View.GONE : View.VISIBLE); // (its options say it already)
        paintChange();
        confirmApprove.setVisibility(asking ? View.GONE : View.VISIBLE);
        confirmText.setText(shownCard.text);
        cardScroll.scrollTo(0, 0); // (from its start, not where the last card was left)
        confirmCard.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------ cards by voice (issue #27)

    /**
     * With "Read replies aloud" on, a card is read aloud too (someone using the phone without looking at it would
     * not know the agent is waiting). With "Answer cards by voice" on as well, Buddy then listens for the answer:
     * "approve" or "deny" for an approval, an option or the user's own words for a question. Not while the phone is
     * locked: there an approval takes the fingerprint.
     */
    private void speakCard(final Card card) {
        if (!Prefs.speakReplies(svc) || CodexLive.on()) return;
        if (Voice.listening()) { // Not over the user's dictation; read once it's done
            final ConfirmCallback waiting = card.cb;
            root.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (pendingConfirm != waiting) return; // answered by hand meanwhile
                    if (Voice.listening()) root.postDelayed(this, 500);
                    else speakCard(card);
                }
            }, 500);
            return;
        }
        String said = card.options == null ? svc.getString(R.string.voice_card_approval, card.text)
                : svc.getString(R.string.voice_card_question, card.text, android.text.TextUtils.join(", ", card.options));
        final boolean answer = Prefs.voiceCards(svc);
        if (answer && card.options == null) said += " " + svc.getString(R.string.voice_card_hint);
        Voice.speak(svc, said);
        if (!answer) return;
        final ConfirmCallback cb = card.cb;
        final long from = SystemClock.elapsedRealtime();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (pendingConfirm != cb) return; // answered by hand meanwhile
                long waited = SystemClock.elapsedRealtime() - from;
                if ((Voice.isSpeaking() || waited < 2500) && waited < 120_000) { // until it's read out
                    root.postDelayed(this, 300);
                    return;
                }
                listenForCard(card, 0);
            }
        }, 1200);
    }

    private void listenForCard(final Card card, final int tries) {
        final ConfirmCallback cb = card.cb;
        if (pendingConfirm != cb || Triggers.locked(svc) || changing) return;
        if (Voice.listening()) { // Starting to listen would cancel the user's dictation
            root.postDelayed(() -> listenForCard(card, tries), 500);
            return;
        }
        Voice.listenForAnswer(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
            }

            @Override
            public void onFinal(String text) {
                // cut off (the panel closed, the chat left) and half heard: no answer, the card waits for one by hand
                if (Voice.takeInterrupted() || pendingConfirm != cb || Triggers.locked(svc)) return;
                String heard = " " + text.toLowerCase(Ui.locale(windowContext)).replaceAll("[\\p{Punct}¿¡。、，！？]+", " ").replaceAll("\\s+", " ").trim() + " ";
                if (card.options != null) { // an option by its words, or what was said as the user's own answer
                    for (String o : card.options) {
                        String opt = " " + o.toLowerCase(Ui.locale(windowContext)).replaceAll("[\\p{Punct}]+", " ").replaceAll("\\s+", " ").trim() + " ";
                        if (opt.trim().length() > 0 && heard.contains(opt)) {
                            answerOption(o);
                            return;
                        }
                    }
                    answerOption(text.trim());
                    return;
                }
                boolean yes = heardOne(heard, R.string.voice_card_yes), no = heardOne(heard, R.string.voice_card_no);
                if (yes != no) answerConfirm(yes);
                else if (tries < 2) { // neither, or both: asked once more, never guessed
                    Voice.speak(svc, svc.getString(R.string.voice_card_hint));
                    root.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (pendingConfirm != cb) return;
                            if (Voice.isSpeaking()) root.postDelayed(this, 300);
                            else listenForCard(card, tries + 1);
                        }
                    }, 1500);
                }
            }

            @Override
            public void onEnd(String message) { // silence: the card goes on waiting, as without voice
            }
        });
    }

    /** Is one of the words or phrases of that list (comma-separated, in the app's language) in what was heard? */
    private boolean heardOne(String heard, int list) {
        for (String w : svc.getString(list).split(",")) {
            String x = w.trim().toLowerCase(Ui.locale(windowContext));
            if (!x.isEmpty() && heard.contains(" " + x + " ")) return true;
        }
        return false;
    }

    /**
     * The card was answered or taken down: the next waiting one, if any, shows (a deleted chat's is denied), once the
     * words being dictated are in the box (see wordsComing). After the last one, the chat the user was writing in when
     * the first came is back, with its words.
     */
    private void showNext() {
        lendBox(); // (a card from outside is gone: the box is the chat's again)
        boolean waited = wordsBy != 0;
        while (pendingConfirm == null && !queued.isEmpty()) {
            Card next = queued.peek();
            if (next.chat != null && sessions.find(next.chat) == null) {
                queued.poll();
                next.cb.onAnswer(false, null);
                continue;
            }
            if (wordsComing(next)) break;
            boxFor(next); // (as in present; here the card waits still, which keeps what was half typed for it: see draftsKeep)
            queued.poll();
            present(next);
            // locked while it waited: its notice goes up, as for a card that comes (BuddyCore, which did it if it was then)
            if (waited && !next.noticed) Triggers.approvalShown(svc, next, next.countdown, next.options == null, next.open ? next.options : null);
        }
        if (pendingConfirm == null && queued.isEmpty() && !wordsComing(null)) {
            String id = drafts.home(sessions.current.id);
            Sessions.Session home = id == null ? null : sessions.find(id);
            if (home != null) {
                boolean unread = home.unread;
                cardMovesBox(home, true);
                sessions.select(home);
                home.unread = unread; // (a reply that came meanwhile: read once the panel shows it, see updateViewing)
                hub.changed();
            }
        }
        paintCardLabel();
        applyEnabled(); // no card left: a bubble that was up only for it goes again (answered while it was folded)
    }

    private void setCardLabel(String label) {
        cardLabel = label;
        paintCardLabel();
    }

    /** "Approval · 1 of 3" while more cards wait behind this one. */
    private void paintCardLabel() {
        confirmLabel.setText(queued.isEmpty() ? cardLabel
                : svc.getString(R.string.card_label_queue, cardLabel, queued.size() + 1));
    }

    /**
     * Every card waiting for the user, the shown one first: {chat id (null: another session), text, "ask" or "", the
     * paired computer that asks or null}.
     */
    java.util.List<String[]> openCards() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (pendingConfirm != null && shownCard != null) out.add(new String[]{shownCard.chat, shownCard.text, shownCard.options != null ? "ask" : "", shownCard.from});
        for (Card c : queued) out.add(new String[]{c.chat, c.text, c.options != null ? "ask" : "", c.from});
        return out;
    }

    /** A card waits for the user in this chat (shown or queued). */
    boolean waitingIn(Sessions.Session s) {
        if (s == null) return false;
        if (pendingConfirm != null && shownCard != null && s.id.equals(shownCard.chat)) return true;
        for (Card c : queued) if (s.id.equals(c.chat)) return true;
        return false;
    }

    /**
     * The user opened this card from "Waiting for you" (chat null: from another session, which has no chat; several
     * of those are told apart by their text): queued, it shows now, and the shown one waits its turn again (not one
     * with a countdown running or a change being typed: that stays).
     */
    void bringForward(String chat, String text) {
        if (pendingConfirm == null || shownCard == null || countdownEnd != 0 || changing) return;
        if (java.util.Objects.equals(chat, shownCard.chat) && text.equals(shownCard.text)) return;
        Card next = null;
        for (Card c : queued) if (java.util.Objects.equals(chat, c.chat) && text.equals(c.text)) {
            next = c;
            break;
        }
        if (next == null) return;
        queued.remove(next);
        queued.addFirst(shownCard);
        queued.addFirst(next);
        pendingConfirm = null;
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        showNext();
    }

    /** How many cards wait for the user, the shown one included. */
    int cardCount() {
        return queued.size() + (pendingConfirm == null ? 0 : 1);
    }

    /** An approval card is waiting for the user (the agent must not tap anything meanwhile). */
    boolean confirming() {
        return pendingConfirm != null || !queued.isEmpty(); // (queued alone: it waits for the user's last words)
    }

    /** The chat panel is open (the user is talking to Buddy). */
    boolean expanded() {
        return expanded;
    }

    /** The agent stopped waiting for this card (timed out, stopped or stale): take it down, or out of the queue. */
    void cancelConfirm(ConfirmCallback cb) {
        if (pendingConfirm != cb) {
            queued.removeIf(c -> c.cb == cb);
            paintCardLabel();
            hub.changed();
            return;
        }
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        refreshStatus();
        hub.changed();
        showNext();
    }

    private Button optionButton(String label, boolean muted, View.OnClickListener onClick) {
        Button b = actionButton(label, muted ? Ui.CARD : Ui.CARD2);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(muted ? Ui.MUTED : Ui.TEXT);
        if (!muted) b.setBackground(rounded(Ui.CARD2, 16, Theme.withAlpha(Ui.ACCENT, 0x40), 1));
        b.setOnClickListener(onClick);
        return b;
    }

    /** A question's answers: one under the other, or side by side in landscape, where the panel is short. */
    private void layoutOptions() {
        Rect sc = screen();
        boolean side = sc.width() > sc.height();
        confirmOptions.setOrientation(side ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < confirmOptions.getChildCount(); i++) {
            LinearLayout.LayoutParams p = side
                    ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.topMargin = dp(6);
            if (side && i > 0) p.setMarginStart(dp(6));
            confirmOptions.getChildAt(i).setLayoutParams(p);
        }
    }

    private void answerOption(String option) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cb != null) shownCard.note(svc, cardChat, true, option, false);
        if (cb != null) cb.onAnswer(true, option);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    @Override
    boolean answerFromNotice(long card, boolean approved, String option) {
        if (pendingConfirm == null || shownCard == null || shownCard.id != card) return false;
        if (option != null) {
            if (!asking || askOptions == null || !askOptions.contains(option)) return false;
            answerOption(option);
        } else {
            if (asking) return false;
            answerConfirm(approved);
        }
        return true;
    }

    @Override
    boolean answerQuestion(long card, String words) {
        if (pendingConfirm != null && shownCard != null && shownCard.id == card) {
            if (!asking || !shownCard.open) return false;
            String option = NoticeReply.option(askOptions, words);
            if (option != null) answerOption(option);
            else answerChange(words);
            return true;
        }
        for (Card c : queued) {
            if (c.id != card || c.options == null || !c.open) continue;
            String option = NoticeReply.option(c.options, words);
            queued.remove(c);
            c.note(svc, c.chat == null ? null : sessions.find(c.chat), option != null, option != null ? option : words, false);
            c.cb.onAnswer(option != null, option != null ? option : words);
            paintCardLabel();
            hub.changed();
            return true;
        }
        return false;
    }

    /** The screen went dark with a card waiting: it gets its notification (see Triggers.approvalShown). */
    @Override
    void noticeWaitingCard() {
        if (pendingConfirm == null || shownCard == null) return;
        Triggers.approvalShown(svc, shownCard, 0, !asking && shownCard.open,
                asking && shownCard.open ? askOptions : null);
    }

    private void answerConfirm(boolean approved) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cb != null) shownCard.note(svc, cardChat, approved, null, false);
        if (cb != null) cb.onAnswer(approved, null);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    // --------------------------------------------------------------- views

    /** What a tool is doing right now (see setActivity), shown in the pill for a few seconds. */
    private String activity;
    private boolean activityBrowser;
    /** The browser tab of that step (see Browser.key), for the thumbnail. */
    private String activityTab;
    /** The chat whose agent took that step (null: an agent outside Buddy's chats). */
    private String activityChat;
    private long activityAt;
    private static final long ACTIVITY_MS = 8_000;
    /** Working off the screen: how long the small pill shows something new (see refreshStatus). */
    private static final long BG_PILL_MS = 4_000;
    private String bgShown;
    private long bgAt;
    private final Runnable bgHide = this::refreshStatus;
    private final Runnable activityExpired = this::refreshStatus;

    /**
     * A tool's step ("Tapping “Send”"); browserTab: the background browser's tab it's in (it isn't using the phone), or
     * null; chat: whose agent it is (null: one outside Buddy's chats).
     */
    void setActivity(String text, String browserTab, String chat) {
        activity = text;
        activityChat = chat;
        activityBrowser = browserTab != null;
        activityTab = browserTab;
        activityAt = android.os.SystemClock.elapsedRealtime();
        if (browserTab != null) screenSeen.put(browserTab, activityAt);
        svc.mainHandler().removeCallbacks(activityExpired);
        svc.mainHandler().postDelayed(activityExpired, ACTIVITY_MS + 100);
        refreshStatus();
    }

    /**
     * External status (the notify tool, an install's steps): shown on the calling chat's line until its next step.
     * chat: whose agent it is (null: one outside Buddy's chats, or a rule's check: the chat shown).
     */
    void setStatus(String text, String chat) {
        Sessions.Session s = chat == null ? sessions.current : sessions.find(chat);
        if (s != null && text != null && !text.isEmpty()) {
            s.status = text;
            // a sub-agent's or a team member's of the chat shown: that chat's line says it too
            if (s != sessions.current && hub.topChat(s) == sessions.current) sessions.current.status = text;
        }
        refreshStatus(); // (the chat screen's line reads it at its next tick, its list at the next change)
    }

    /** Pill, face, badge and header from the hub's state. */
    private void refreshStatus() {
        running = hub.runningCount() > 0;
        boolean working = running || controlling;
        if (working && !wasWorking) maybePeek();
        wasWorking = working;
        boolean paused = svc.paused();
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        boolean browsing = fresh && activityBrowser && !controlling; // only the background browser: the phone is free
        // working, but not on the screen (the background browser, Linux tools, thinking): the phone is the user's, so
        // the pill says so above the status and the ring is calm; on the screen (ControlIndicator) the look stays loud
        boolean background = !paused && !controlling && (running || browsing) && pendingConfirm == null;
        // (what the chats say is read only when the pill shows it: it may read the engine's progress; working in the
        // background, only for the few seconds the pill shows, see below)
        String text = pendingConfirm == null ? (paused || controlling || browsing || background ? null : hub.pillText())
                : handsOn ? svc.getString(R.string.bubble_pill_hands_on, clip(confirmText.getText().toString(), 90))
                : svc.getString(asking ? R.string.bubble_pill_waiting_answer : R.string.bubble_pill_waiting_approval);
        if (paused && pendingConfirm == null) {
            text = svc.getString(R.string.bubble_pill_paused);
        } else if (controlling && pendingConfirm == null) {
            // each step shows for a few seconds, then the pill goes until the next one (issue #73: a long phone command
            // kept it on the screen the whole time); the working ring and the screen's edge still say it's at work
            String step = fresh && !activityBrowser ? activity : null;
            text = step == null || step.isEmpty() ? null : svc.getString(R.string.bubble_using_phone_status, step);
            if (text == null && menuOpen && running) text = hub.pillText();
        } else if (browsing && pendingConfirm == null) {
            text = activity;
        }
        // Whose screen the picture shows. With several agents at work their steps alternate, and following the latest
        // one made the picture jump between them and close on every step that had no screen. So it stays on the
        // screen it shows (or the one the user paged to) for as long as that agent works there, and only then moves
        // on: to the latest step's screen, or the first there is.
        String want = null;
        if (!paused && pendingConfirm == null && !controlling) {
            java.util.List<String> keys = thumbKeys();
            if (thumbPick != null && !keys.contains(thumbPick)) thumbPick = null;
            if (thumbPick != null) want = thumbPick;
            else if (thumbTab != null && keys.contains(thumbTab) && screenFresh(thumbTab)) want = thumbTab;
            // the latest step's screen, unless its agent is done (its screen shows nothing any more); an agent
            // outside Buddy's chats has no chat to be done
            else if (browsing && activityTab != null && (keys.contains(activityTab) || thumbName(activityTab).isEmpty())) want = activityTab;
            else { // the screen that last had a step, if one did lately: an agent that only thinks shows nothing
                long best = 0;
                for (String k : keys) {
                    Long t = screenSeen.get(k);
                    if (t != null && t > best && screenFresh(k)) {
                        best = t;
                        want = k;
                    }
                }
            }
        }
        thumbTab = want;
        if (!paused && !background && (controlling || browsing || hub.runningCount() > 0) && pendingConfirm == null && !Prefs.menuHinted(svc)) {
            text = text == null ? svc.getString(R.string.bubble_pill_hold_hint)
                    : svc.getString(R.string.bubble_pill_status_hold_hint, text);
        }
        if (!noteListening) { // while dictating a note the pill shows what's heard
            CharSequence shown = text;
            boolean small = false;
            if (background && (text != null || running)) {
                // working off the screen: the phone is the user's, so the pill is small and brief, one line for a few
                // seconds when there's something new (it stayed on the screen the whole time); the calm ring says the rest
                // (an agent outside Buddy's chats in the background browser: its own step, no chat's text)
                long t = android.os.SystemClock.elapsedRealtime();
                // new is a chat starting or ending, another chat taking the latest step, or a reply: not every step
                Sessions.Session about = hub.pillChat();
                int n = hub.runningCount();
                String now = n == 0 ? text.toString() : null;
                String key = n + "|" + (about == null ? "" : about.id) + (n == 0 ? "|" + now : "");
                if (!key.equals(bgShown)) {
                    bgShown = key;
                    bgAt = t;
                }
                if (n > 0 && (menuOpen || t - bgAt < BG_PILL_MS)) now = hub.pillText(); // (the chats' words, while they show)
                small = !menuOpen;
                shown = now;
                if (now == null || (!menuOpen && t - bgAt >= BG_PILL_MS)) shown = null;
                else if (!menuOpen) {
                    root.removeCallbacks(bgHide);
                    root.postDelayed(bgHide, BG_PILL_MS - (t - bgAt) + 50);
                }
            } else bgShown = null;
            if (radial.beside()) shown = null; // (the menu is where the line would be)
            // (on the accent pill of an agent in control, in the words' colour)
            pillSpin(menuOpen && shown != null && working && !paused && pendingConfirm == null, controlling ? Ui.ON_ACCENT : Ui.ACCENT);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, small ? 11 : 13);
            pill.setPaddingRelative(dp(small ? 9 : 12), dp(small ? 4 : 8), dp(small ? 9 : 12), dp(small ? 4 : 8));
            pill.setMaxWidth(dp(small ? 170 : 250));
            pill.setMaxLines(small ? 1 : 2);
            pill.setText(shown == null ? "" : shown);
            pill.setVisibility(shown == null ? View.GONE : View.VISIBLE);
        }
        ring.setCalm(background);
        // in control: a solid accent pill, so it's clear not to touch the phone
        pill.setTextColor(controlling ? Ui.ON_ACCENT : Ui.TEXT);
        pill.setBackground(rounded(controlling ? Ui.ACCENT : Ui.BG, 18, Ui.ACCENT, 1));
        badge.setVisibility(!expanded && hub.anyUnread() ? View.VISIBLE : View.GONE);
        updateThumb();
        setWorking(!paused && (running || controlling || browsing));
        updateHeader();
        if (cardOnly) { // whatever the refresh showed again stays out of the way of the card on its own
            for (int i = 0; i < panel.getChildCount(); i++) {
                View v = panel.getChildAt(i);
                if (v != confirmCard && !(changing && v == composer) && v.getVisibility() != View.GONE) {
                    if (!beforeCardOnly.containsKey(v)) beforeCardOnly.put(v, v.getVisibility());
                    v.setVisibility(View.GONE);
                }
            }
        }
        if (!expanded) {
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
        }
    }

    /** A spinner before the line's words, while the hold menu shows what goes on. */
    private void pillSpin(boolean on, int tint) {
        if (on == pillSpins && (!on || tint == pillSpinTint)) return;
        pillSpins = on;
        pillSpinTint = tint;
        android.graphics.drawable.Drawable d = on ? Ui.spinner(windowContext, 16).getIndeterminateDrawable() : null;
        if (d != null) {
            d.setBounds(0, 0, dp(16), dp(16));
            d.setTint(tint);
        }
        // (left and right as the language reads: the bubble's row is mirrored on the right edge whatever it is)
        boolean rtl = Ui.rtl(windowContext);
        pill.setCompoundDrawables(rtl ? null : d, null, rtl ? d : null, null);
        pill.setCompoundDrawablePadding(dp(8));
        if (d instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) d).start();
    }

    private boolean pillSpins;
    private int pillSpinTint;

    // ------------------------------------------------------ browser thumbnail

    private FrameLayout thumbWindow;
    private WindowManager.LayoutParams thumbLp;
    private BrowserThumb thumb;
    /** The tab the pill says an agent browses now, the one being watched, and the one the user swiped away (when). */
    private String thumbTab, thumbWatching;
    /**
     * Made tiny by the user (dragged off a side): the picture sits inside the pill, next to its text, until a tap on
     * it brings it back. Kept (Prefs.thumbMini), so it starts the way the user last left it.
     */
    private boolean thumbMini;

    /**
     * A window of its own (in the bubble's, the space under the face beside it would take the app's touches), added
     * after the bubble's so it's above it.
     */
    private void createThumb() {
        thumbWindow = new FrameLayout(windowContext);
        thumb = new BrowserThumb(windowContext, new BrowserThumb.Actions() {
            @Override
            public void open() {
                if (thumbTab == null) return;
                if (thumbTab.startsWith(Background.KEY)) { // a background chat's screen: its chat has the bigger picture
                    String id = thumbTab.substring(Background.KEY.length());
                    if (OutsideSessions.outside(id)) { // a session outside Buddy's: the Sessions tab shows it, with Stop
                        startOnHost(new android.content.Intent(svc, MonitorActivity.class)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                        return;
                    }
                    if (sessions.find(id) == null) return;
                    startOnHost(new android.content.Intent(svc, ChatActivity.class).putExtra("id", id)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                }
                startOnHost(new android.content.Intent(svc, BrowserActivity.class).putExtra("key", thumbTab)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            }

            @Override
            public void dismiss() { // not gone: tiny, in the pill
                thumbMini = true;
                Prefs.setThumbMini(svc, true);
                updateThumb();
            }

            @Override
            public void page(int by) { // the next agent's screen, round and round
                java.util.List<String> keys = thumbKeys();
                if (keys.size() < 2) return;
                int at = keys.indexOf(thumbTab);
                thumbPick = keys.get(at < 0 ? 0 : (at + by + keys.size()) % keys.size());
                thumbTab = thumbPick;
                updateThumb();
            }

            @Override
            public void restore() {
                thumbMini = false;
                Prefs.setThumbMini(svc, false);
                updateThumb();
            }

            @Override
            public void drag(float dx, float dy) {
                if (!thumbDragging) { // taken from where it is now, wherever that was counted from
                    int[] at = new int[2];
                    thumbWindow.getLocationOnScreen(at);
                    thumbDragX = at[0];
                    thumbDragY = thumbLp.y;
                    thumbDragging = true;
                }
                thumbLp.gravity = Gravity.TOP | Gravity.START;
                thumbLp.x = Math.round(thumbDragX + dx);
                thumbLp.y = Math.round(thumbDragY + dy);
                try {
                    wm.updateViewLayout(thumbWindow, thumbLp);
                } catch (Exception ignored) {
                }
            }

            @Override
            public void drop(float dx, float dy, boolean cancelled) {
                if (!thumbDragging) return;
                thumbDragging = false;
                Rect all = wm.getCurrentWindowMetrics().getBounds();
                int x = Math.round(thumbDragX + dx), y = Math.round(thumbDragY + dy), mid = x + thumbLp.width / 2;
                if (!cancelled && (mid < all.left || mid > all.right)) { // dragged off a side: hidden for this run
                    dismiss();
                    return;
                }
                int[] home = thumbHome(thumbLp.width);
                if (home != null && Math.abs(x - home[0]) < dp(28) && Math.abs(y - home[1]) < dp(28)) {
                    thumbX = thumbY = -1; // let go at its place under the pill: it goes with the bubble again
                } else {
                    thumbX = x / (float) Math.max(1, all.width());
                    thumbY = y / (float) Math.max(1, all.height());
                }
                Prefs.setThumbPlace(svc, thumbX, thumbY);
                updateThumb();
            }

            @Override
            public void resize(int width) {
                int full = usable().width();
                if (full <= 0) return;
                float scale = Math.max(THUMB_MIN, Math.min(THUMB_MAX, width / (float) full));
                if (Math.abs(scale - thumbScale) < 0.004f) return;
                thumbScale = scale;
                placeThumb();
                root.removeCallbacks(saveThumbScale); // kept once the finger rests
                root.postDelayed(saveThumbScale, 400);
            }
        });
        thumbScale = Prefs.thumbScale(svc);
        thumbMini = Prefs.thumbMini(svc);
        float[] place = Prefs.thumbPlace(svc);
        thumbX = place[0];
        thumbY = place[1];
        thumbWindow.addView(thumb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        thumbWindow.setVisibility(View.GONE);
        // the bubble's own flags, so its position counts from the same place (see placeThumb)
        thumbLp = new WindowManager.LayoutParams(dp(160), dp(328),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        thumbLp.gravity = Gravity.TOP | Gravity.START;
        wm.addView(thumbWindow, thumbLp);
    }

    /**
     * The live thumbnail shows while the pill says an agent browses, unless swiped away or that tab is open full screen,
     * and only while the bubble shows and stays still: it watches the tab's frames (Browser.watch, the screencast the
     * live views use) only then.
     */
    private void updateThumb() {
        if (thumbWindow == null) return;
        boolean moving = faceDragging() || (windowAnim != null && windowAnim.isRunning());
        boolean on = thumbTab != null && !thumbTab.equals(BrowserActivity.front)
                && !expanded && !locked && !moving && !menuOpen && root.getVisibility() == View.VISIBLE
                && pill.getVisibility() == View.VISIBLE
                && (thumbTab.startsWith(Background.KEY) || Browser.available(svc));
        if (on) on = placeThumb();
        if (on) { // several agents with a screen: the picture says which one it shows, and pages through them
            java.util.List<String> keys = thumbKeys();
            int at = keys.indexOf(thumbTab);
            thumb.setPager(at + 1, at < 0 ? 0 : keys.size(), thumbName(thumbTab)); // (a screen not in the list: no pager)
        }
        if (!on || !thumbMini) pillRoom(0, false);
        thumbWindow.setVisibility(on ? View.VISIBLE : View.GONE);
        String want = on ? thumbTab : null;
        if (java.util.Objects.equals(want, thumbWatching)) return;
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        backgroundPoll = null;
        thumbWatching = want;
        if (want == null) return;
        thumb.clear();
        if (want.startsWith(Background.KEY)) watchBackground(want.substring(Background.KEY.length()));
        else Browser.watch(svc, want, thumb);
    }

    /** The poll that feeds the thumbnail a background chat's screen; another one, or null, ends it. */
    private Runnable backgroundPoll;

    private void watchBackground(final String chat) {
        backgroundPoll = new Runnable() {
            @Override
            public void run() {
                if (backgroundPoll != this) return;
                final Runnable me = this;
                new Thread(() -> {
                    byte[] jpg = Background.frame(svc, chat, 480, 70);
                    android.graphics.Bitmap b = jpg == null ? null : android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b != null && backgroundPoll == me) thumb.onFrame(b, b.getWidth(), b.getHeight());
                }).start();
                root.postDelayed(this, 700);
            }
        };
        root.post(backgroundPoll);
    }

    /**
     * Under the pill, on the bubble's side like the pill: about 40% of the screen's width at the page's shape, smaller
     * if it would run off the bottom. False: no room.
     */
    /** The picture's width as a share of the screen's: the user's own (Prefs.thumbScale), within these. */
    private static final float THUMB_MIN = 0.16f, THUMB_MAX = 0.62f;
    private float thumbScale = 0.4f;
    private final Runnable saveThumbScale = new Runnable() {
        @Override
        public void run() {
            Prefs.setThumbScale(svc, thumbScale);
        }
    };

    /** The user's own place for the picture (shares of the screen; x < 0: under the pill, with the bubble). */
    private float thumbX = -1, thumbY = -1;
    private boolean thumbDragging;
    private float thumbDragX, thumbDragY;

    /** Where the picture sits under the pill, as left and top from the screen's corner; null before the pill's layout. */
    private int[] thumbHome(int w) {
        if (pill.getHeight() == 0) return null;
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        int fromEdge = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
        int width = wm.getCurrentWindowMetrics().getBounds().width();
        return new int[]{right ? width - fromEdge - w : fromEdge, lp.y + pill.getBottom() + dp(6)};
    }

    /** When each screen (a key as thumbTab's) last had a step: the picture stays on one only while it is in use. */
    private final java.util.Map<String, Long> screenSeen = new java.util.HashMap<>();
    private static final long SCREEN_FRESH_MS = 20_000;

    private boolean screenFresh(String key) {
        Long t = screenSeen.get(key);
        return t != null && SystemClock.elapsedRealtime() - t < SCREEN_FRESH_MS;
    }

    /** The screen the user paged the picture to (a key as thumbTab's), or null: the latest step's. */
    private String thumbPick;

    /** Every screen there is to show now: working chats' and sub-agents' hidden screens and browser tabs. */
    private java.util.List<String> thumbKeys() {
        java.util.List<Sessions.Session> l = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) if (s.running) l.add(s); // only these have a screen worth watching
        // a fixed order (the chat list's own changes with every message): a chat, then its sub-agents as started
        java.util.Collections.sort(l, (x, y) -> {
            int c = (x.parent.isEmpty() ? x.id : x.parent).compareTo(y.parent.isEmpty() ? y.id : y.parent);
            if (c != 0) return c;
            if (x.parent.isEmpty() != y.parent.isEmpty()) return x.parent.isEmpty() ? -1 : 1;
            return Integer.compare(x.slot, y.slot);
        });
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (Sessions.Session s : l) {
            if (!s.running) continue; // a finished agent's screen rests until it closes: nothing to watch
            if (Background.displayOf(s.id) != android.view.Display.DEFAULT_DISPLAY) keys.add(Background.KEY + s.id);
            else if (Browser.running() && Browser.hasTab(Browser.key(s.id))) keys.add(Browser.key(s.id));
        }
        // sessions from outside Buddy working on a hidden screen of their own (a paired computer, Termux)
        java.util.List<String> outside = OutsideSessions.outsideActive();
        java.util.Collections.sort(outside); // a fixed order, as the chats': taking turns doesn't move the pager
        for (String k : outside) if (OutsideSessions.outsideHidden(k)) keys.add(Background.KEY + k);
        return keys;
    }

    /** Whose screen a key is: the chat's or sub-agent's name. */
    private String thumbName(String key) {
        if (key == null) return "";
        for (Sessions.Session s : sessions.all)
            if (key.equals(Background.KEY + s.id) || key.equals(Browser.key(s.id))) return s.label();
        if (key.startsWith(Background.KEY) && OutsideSessions.outside(key.substring(Background.KEY.length())))
            return OutsideSessions.outsideName(svc, key.substring(Background.KEY.length()));
        return "";
    }

    private LinearLayout helpersList;
    private String helpersShown = "";

    /** A row over the chat: the chat it opens (null: none), its dot's colour, name and word; here: the chat shown. */
    private static final class HelperRow {
        final Sessions.Session opens;
        final int dot;
        final String name, word;
        final boolean here;

        HelperRow(Sessions.Session opens, int dot, String name, String word, boolean here) {
            this.opens = opens;
            this.dot = dot;
            this.name = name;
            this.word = word;
            this.here = here;
        }
    }

    /**
     * The open chat's team and sub-agents as rows above its messages (dot, name, state) in the chat screen's words: a
     * team's leader, then its members (in a member's chat too, that one marked), then the chat's sub-agents; in a
     * sub-agent's chat, whose it is. A tap opens one in the app.
     */
    private void renderHelpers(Sessions.Session ses) {
        if (helpersList == null) return;
        java.util.List<HelperRow> l = new java.util.ArrayList<>();
        if (ses != null) {
            // (as the chat screen's team bar: a member's own chat shows its team too)
            Sessions.Session owner = ses.parent.isEmpty() ? ses : ses.member.isEmpty() ? null : hub.sessions.find(ses.parent);
            Team t = owner == null ? null : owner.team;
            if (t != null) {
                l.add(new HelperRow(owner, owner.running ? Ui.ACCENT : Ui.OK, svc.getString(R.string.team_leader),
                        TeamUi.leaderWord(windowContext, owner, Team.waits(hub, owner)), owner == ses));
                for (Team.Member m : t.members) {
                    Sessions.Session h = Team.session(hub, owner.id, m.id);
                    l.add(new HelperRow(h, dotOf(h), m.name, TeamUi.state(windowContext, h), h == ses));
                }
            }
            if (ses.parent.isEmpty()) for (Sessions.Session h : Helpers.of(hub, ses.id))
                l.add(new HelperRow(h, dotOf(h), h.title, TeamUi.helperWord(windowContext, h), false));
            else if (ses.member.isEmpty()) { // a sub-agent's chat: back to the chat that started it
                Sessions.Session parent = hub.sessions.find(ses.parent);
                if (parent != null) l.add(new HelperRow(parent, Ui.MUTED, svc.getString(R.string.helper_of, parent.label()), "", false));
            }
        }
        StringBuilder sig = new StringBuilder();
        for (HelperRow h : l)
            sig.append(h.opens == null ? "" : h.opens.id).append(h.dot).append(h.name).append(h.word).append(h.here).append('|');
        if (sig.toString().equals(helpersShown)) return;
        helpersShown = sig.toString();
        helpersList.removeAllViews();
        helpersList.setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        if (l.isEmpty()) return;
        LinearLayout rows = new LinearLayout(windowContext);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (final HelperRow h : l) {
            LinearLayout r = new LinearLayout(windowContext);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(2), dp(7), dp(2), dp(7));
            r.setMinimumHeight(dp(44));
            r.addView(Ui.dot(windowContext, h.dot, 8));
            TextView n = Ui.single(Ui.text(windowContext, h.name, 13, Ui.TEXT));
            if (h.here) n.setTypeface(Ui.sans(windowContext, 600)); // (the chat shown, marked as on the team's bar)
            n.setPaddingRelative(dp(8), 0, dp(8), 0);
            r.addView(n, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (!h.word.isEmpty()) {
                TextView st = Ui.single(Ui.text(windowContext, h.word, 12, h.here ? Ui.TEXT : Ui.MUTED));
                st.setMaxWidth(dp(150));
                r.addView(st);
            }
            boolean opens = h.opens != null && !h.here;
            View chevron = Ui.icon(windowContext, R.drawable.ms_chevron_right, Ui.MUTED, 16);
            if (!opens) chevron.setVisibility(View.INVISIBLE); // (the words stay in line with the others')
            r.addView(chevron);
            if (opens) r.setOnClickListener(v -> {
                startOnHost(new android.content.Intent(svc, ChatActivity.class).putExtra("id", h.opens.id)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                collapse();
            });
            rows.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (l.size() > 3) { // many: they scroll (half of the fourth shows), the messages keep their room
            ScrollView down = new ScrollView(windowContext);
            down.setOverScrollMode(View.OVER_SCROLL_NEVER);
            down.addView(rows);
            helpersList.addView(down, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3 * 44 + 22)));
        } else helpersList.addView(rows);
    }

    /** A sub-agent's or member's dot, as its card has it: at work, failed, stopped, or done (ready). */
    private static int dotOf(Sessions.Session h) {
        if (h == null) return Ui.OK;
        return h.running ? Ui.ACCENT : "failed".equals(h.outcome) ? Ui.ERR : "stopped".equals(h.outcome) ? Ui.MUTED : Ui.OK;
    }

    private int pillRoomPx;
    private boolean pillRoomRight;

    /** Room inside the pill, at one end, for the tiny picture (0: none): its text moves over. */
    private void pillRoom(int px, boolean right) {
        if (px == pillRoomPx && (px == 0 || right == pillRoomRight)) return;
        pillRoomPx = px;
        pillRoomRight = right;
        pill.setMinHeight(px > 0 ? dp(48) : 0);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(12) + (right ? 0 : px), dp(8), dp(12) + (right ? px : 0), dp(8));
    }

    private boolean placeThumb() {
        if (thumbDragging) return true; // it follows the finger meanwhile
        if (pill.getHeight() == 0) return false; // not laid out yet: its layout listener comes back here
        Rect usable = usable();
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        thumb.setMini(thumbMini);
        if (thumbMini) { // tiny, inside the pill at the end the full picture hangs from
            int mh = dp(40), mw = mh * Browser.WIDTH / Browser.HEIGHT;
            pillRoom(mw + dp(6), right);
            thumbLp.width = mw;
            thumbLp.height = mh;
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft()) + dp(6);
            thumbLp.y = lp.y + pill.getTop() + Math.max(dp(3), (pill.getHeight() - mh) / 2);
            try {
                wm.updateViewLayout(thumbWindow, thumbLp);
            } catch (Exception ignored) {
            }
            return true;
        }
        boolean free = thumbX >= 0;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        int below = pill.getBottom() + dp(6);
        int room = free ? usable.height() - dp(12) : usable.bottom - loc[1] - below - dp(12);
        int w = Math.min(Math.round(usable.width() * thumbScale), room * Browser.WIDTH / Browser.HEIGHT);
        if (w < dp(56)) return false;
        int h = w * Browser.HEIGHT / Browser.WIDTH;
        thumbLp.width = w;
        thumbLp.height = h;
        if (free) { // where the user put it, kept on the screen
            Rect all = wm.getCurrentWindowMetrics().getBounds();
            thumbLp.gravity = Gravity.TOP | Gravity.START;
            thumbLp.x = Math.max(usable.left, Math.min(usable.right - w, Math.round(thumbX * all.width())));
            thumbLp.y = Math.max(0, Math.min(usable.bottom - usable.top - h, Math.round(thumbY * all.height())));
            thumb.setGripLeft(false);
        } else {
            thumb.setGripLeft(right);
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            // the pill's edge by the face: from the window's right edge when the bubble is on the right
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
            thumbLp.y = lp.y + below;
        }
        try {
            wm.updateViewLayout(thumbWindow, thumbLp);
        } catch (Exception ignored) {
        }
        return true;
    }

    /** The full-screen browser came to the front or went away: no thumbnail over its own tab. */
    void onBrowserScreen() {
        updateThumb();
    }

    /** Thinking face plus a gentle pulse while Claude is working; smiling face when idle. */
    private void setWorking(boolean on) {
        setWorking(on, false);
    }

    private boolean faceDragging() {
        return dismissWindow != null && dismissWindow.getVisibility() == View.VISIBLE;
    }

    /** The drawing on the floating face now (thinking, paused, fired up…). */
    private int faceRes;

    // the drawn face's shadow follows its rounded speech-bubble body (drawable spans 2..54 of 56 units wide, 3..42 tall)
    private static final android.view.ViewOutlineProvider BODY = new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View v, android.graphics.Outline o) {
            float u = v.getWidth() / 56f;
            o.setRoundRect(Math.round(2 * u), Math.round(3 * u), Math.round(54 * u), Math.round(42 * u), 13 * u);
        }
    };

    /** Shows the drawing for this state, or the user's picture (issue #10) in every state, with its own shadow. */
    private void showFace(int res) {
        faceRes = res;
        android.graphics.drawable.Drawable own = Face.bubble(windowContext);
        if (own == null) face.setImageResource(res);
        else if (face.getDrawable() != own) {
            face.setImageDrawable(own);
            // an animated picture (issue #68) plays as it comes on: once, or for good (Settings)
            if (own instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) own).start();
        }
        android.view.ViewOutlineProvider outline = own != null ? null : BODY;
        if (face.getOutlineProvider() != outline) face.setOutlineProvider(outline);
    }

    /** An animated picture on the bubble plays again from its start: the phone was just unlocked (issue #68). */
    void replayFace() {
        if (face.getDrawable() instanceof android.graphics.drawable.Animatable) {
            android.graphics.drawable.Animatable a = (android.graphics.drawable.Animatable) face.getDrawable();
            a.stop();
            a.start();
        }
    }

    /** Buddy's look changed in Settings: the new face now, and in the chat panel's replies. */
    void applyFace() {
        showFace(faceRes);
        replayFace(); // (a new picture, or how it plays: from its start)
        if (!expanded && !showingList) renderCurrent();
    }

    private void setWorking(boolean on, boolean force) {
        ring.setSpinning(on);
        // keep the fired-up / bracing face while the bubble is being dragged
        if (force || !faceDragging()) showFace(on ? R.drawable.bubble_face_thinking
                : svc.paused() ? R.drawable.bubble_face_paused : R.drawable.bubble_face);
        if (on && breathing == null) {
            breathing = ValueAnimator.ofFloat(1f, 0.9f);
            breathing.setDuration(750);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.addUpdateListener(a -> {
                float s = (float) a.getAnimatedValue();
                face.setScaleX(s);
                face.setScaleY(s);
            });
            breathing.start();
        } else if (!on && breathing != null) {
            breathing.cancel();
            breathing = null;
            face.setScaleX(1f);
            face.setScaleY(1f);
        }
    }

    /** The shown chat's turns: steps, thinking and words, folded into one card once each run is over (see Turns). */
    private final Turns turns;
    /** Each step's row as the user left it in the panel (the chat screen keeps its own). */
    private final java.util.Map<Sessions.Msg, Integer> rowState = new java.util.WeakHashMap<>();

    /** What the turns ask of the panel: a small window over other apps, so the step's own screens open in the app. */
    private final class TurnsHost implements Turns.Host {
        private final WorkUi.Host rows = new WorkUi.Host() {
            @Override
            public void full(Sessions.Msg m) {
                openInApp(false, null, sessions.current.messages.indexOf(m)); // (that step's, not just its chat)
            }

            @Override
            public void opened(WorkUi.Row r) {
            }

            @Override
            public void livePicture(Sessions.Msg m) {
                openInApp(false);
            }

            @Override
            public void toggled() {
                pinned = false; // (the row the user touched stays where it is)
            }

            @Override
            public void liveToggle() {
                openInApp(false); // (the run's live panel is in the app)
            }

            @Override
            public boolean liveShown() {
                return false;
            }

            @Override
            public void leaving() {
                collapse(); // (the picture opens over the panel otherwise)
            }

            @Override
            public void words(TextView v, String text) {
                copyOnLongPress(v, text); // (no selection in an overlay window)
            }
        };

        @Override
        public LinearLayout messages() {
            return messages;
        }

        @Override
        public Sessions.Session ses() {
            return renderedFor != null ? renderedFor : sessions.current;
        }

        @Override
        public WorkUi.Host rows() {
            return rows;
        }

        @Override
        public Sessions.Msg found() {
            return null;
        }

        @Override
        public void longPress(View v, java.util.function.Supplier<String> text) {
            copyOnLongPress(v, text);
        }

        @Override
        public void copied() {
            toast(svc.getString(R.string.bubble_copied));
        }

        @Override
        public void oldSteps() {
            String id = ses().id;
            collapse();
            startOnHost(new android.content.Intent(svc, StepsActivity.class).putExtra("id", id)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        @Override
        public java.util.Map<Sessions.Msg, Integer> rowState() {
            return rowState;
        }
    }

    /** The shown chat's run changed while the panel was folded: its rows are synced when it opens. */
    private boolean turnsStale;

    /** The shown chat's turns as it is now: its running ones, or folded once its run is over (as in the chat screen). */
    private void syncTurns() {
        Sessions.Session ses = renderedFor;
        if (ses == null || ses != sessions.current) return;
        // (folded, a run's rows wait for the panel: each change went through all of a long run's steps, see expand)
        turnsStale = ses.running && !expanded;
        if (turnsStale) return;
        if (ses.running) turns.syncLive();
        else turns.endStreams();
        turns.syncOpen();
    }

    /**
     * A message with its files, in the order of the chat screen: the agent's steps and thinking in its turn's rows,
     * pictures under a reply, above what the user wrote. Pictures show, other files are chips that open them (a PDF
     * an agent saved to Downloads, say), and files sent to the chat's Linux tools chips that open Files where they
     * are. In a chat with a team, as there: what the leader or a member said in its
     * frame, and who in the team the user's message went to over it.
     */
    private void showMessage(Sessions.Msg m) {
        if (emptyHint != null) {
            messages.removeView(emptyHint);
            emptyHint = null;
        }
        if (m.kind == Kind.USER || m.turn) turns.endTurn();
        if (TeamUi.framed(m)) turns.gap();
        if (m.kind == Kind.STEP) { // a step or the agent's thinking: a row in its turn (one with files only isn't drawn)
            if (m.text.isEmpty() && !m.files.isEmpty()) return;
            turns.turn(m).step(m);
            followEnd();
            return;
        }
        boolean user = m.kind == Kind.USER;
        boolean sent = user && SystemClock.uptimeMillis() - sentAt < 3000; // (not a rule's or a schedule's)
        // (built in its frame, which then goes in once: the chat's oldest views go as it follows the end)
        LinearLayout frame = TeamUi.frameFor(windowContext, m);
        LinearLayout into = frame != null ? frame : messages;
        int head = frame != null ? frame.getChildCount() : 0;
        if (user && !m.to.isEmpty()) messages.addView(TeamUi.toLine(windowContext, m.to), Ui.overMessage(windowContext));
        if (m.scheduled) add(into, Ui.scheduledTag(windowContext), Ui.overMessage(windowContext)); // sent by Buddy at the chat's scheduled time
        if (user && (!m.files.isEmpty() || !m.linux.isEmpty())) { // with files: over its words, at its end
            LinearLayout col = Ui.column(windowContext);
            col.setGravity(Gravity.END);
            final Sessions.Session ses = renderedFor;
            for (String id : m.files) {
                View av = showFile(col, id, true);
                if (m.text.isEmpty()) messageMenuOnLongPress(av, ses, m); // only files: the menu from them
            }
            for (String path : m.linux) { // a file in the chat's Linux tools: a chip that opens Files where it is
                LinearLayout.LayoutParams lp = Ui.wrap();
                lp.gravity = Gravity.END;
                lp.bottomMargin = dp(4);
                View lv = Ui.linuxFileChip(windowContext, path, folder -> openFiles(ses, folder));
                if (m.text.isEmpty() && m.files.isEmpty()) messageMenuOnLongPress(lv, ses, m);
                col.addView(lv, lp);
            }
            if (!m.text.isEmpty()) {
                LinearLayout.LayoutParams tp = Ui.wrap();
                tp.gravity = Gravity.END;
                tp.setMarginStart(dp(40));
                View tv = userBubble(m.text);
                messageMenuOnLongPress(tv, ses, m);
                col.addView(tv, tp);
            }
            if (m.edited) { // marked under it, as one without files
                LinearLayout.LayoutParams ep = Ui.wrap();
                ep.gravity = Gravity.END;
                col.addView(Ui.editedMark(windowContext), ep);
            }
            LinearLayout.LayoutParams cp = Ui.full();
            cp.topMargin = dp(10);
            messages.addView(col, cp);
        } else if (user) {
            showMessage(into, m.kind, m.text, m);
        } else {
            View v = !m.text.isEmpty() || m.files.isEmpty() ? showMessage(into, m.kind, m.text, m) : null;
            // (its words between steps fold with them, if short: not a team's framed ones)
            if (m.kind == Kind.BUDDY && m.fromName.isEmpty() && v != null) turns.turn(m).said(m, v);
            if (m.kind == Kind.BUDDY) for (String id : m.files) showFile(into, id, false); // pictures the reply names, under it
        }
        if (frame != null && frame.getChildCount() > head) {
            LinearLayout.LayoutParams fp = Ui.full();
            fp.topMargin = dp(12);
            messages.addView(frame, fp);
        }
        if (sent) scrollToEnd(); // what the user just sent shows, wherever they were reading
        else followEnd();
    }

    /** v into the chat, or into a team's frame as the chat screen puts it there: across it, under what's above. */
    private void add(LinearLayout into, View v, LinearLayout.LayoutParams p) {
        if (into != messages) {
            p = Ui.full();
            p.topMargin = dp(6);
        }
        into.addView(v, p);
    }

    /**
     * A message's file as the chat screen draws it (a picture, a tile if it can't be read, or a chip in the user's
     * colour), at the panel's size. user: in its message's column, else under the reply, in line with its text.
     */
    private View showFile(LinearLayout into, final String id, boolean user) {
        View v = Attachments.view(windowContext, id, true, 160, 220, 16, () -> openAttachment(id));
        android.view.ViewGroup.LayoutParams own = v.getLayoutParams(); // (a picture's size)
        LinearLayout.LayoutParams p = own != null ? new LinearLayout.LayoutParams(own.width, own.height) : Ui.wrap();
        if (user) {
            p.gravity = Gravity.END;
            p.bottomMargin = dp(4);
            into.addView(v, p);
            return v;
        }
        p.topMargin = dp(6);
        p.setMarginStart(dp(4)); // in line with the reply's text (no avatar since Buddy 3)
        add(into, v, p);
        return v;
    }

    private void openAttachment(String id) {
        collapse();
        Attachments.open(svc, id);
    }

    /**
     * A link in a reply to a file the shown chat got (see Ui.LinkSpan): that attachment, opened as a tap on it would.
     * False: none.
     */
    boolean openFileNamed(String path) {
        String id = Attachments.named(renderedFor, path);
        if (id == null) return false;
        openAttachment(id);
        return true;
    }

    /** Files for the chat, at a folder of its Linux tools (a sent file's: where it is), as the chat screen opens it. */
    private void openFiles(Sessions.Session ses, String folder) {
        collapse();
        android.content.Intent i = new android.content.Intent(svc, FilesActivity.class)
                .putExtra(FilesActivity.EXTRA_PATH, folder).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        if (ses != null) i.putExtra(FilesActivity.EXTRA_CHAT, ses.id);
        startOnHost(i);
    }

    /** A message's text as its kind draws it, added into the chat or a frame; returns its view (null: nothing drawn). */
    private View showMessage(LinearLayout into, Kind kind, String text, Sessions.Msg m) {
        if (text == null) return null;
        turns.gap();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        View v;
        switch (kind) {
            case USER: {
                View tv = userBubble(text);
                messageMenuOnLongPress(tv, renderedFor, m);
                p.gravity = Gravity.END;
                p.setMarginStart(dp(40));
                if (m.edited) { // marked under it
                    LinearLayout col = Ui.column(windowContext);
                    col.setGravity(Gravity.END);
                    col.addView(tv, Ui.wrap());
                    col.addView(Ui.editedMark(windowContext), Ui.wrap());
                    v = col;
                    break;
                }
                v = tv;
                break;
            }
            case BUDDY: { // Buddy 3: replies read as plain text in the panel, as in the app's chat
                java.util.List<String[]> parts = Ui.tableParts(text);
                if (parts.size() == 1 && "text".equals(parts.get(0)[0])) {
                    v = replyText(text);
                } else { // a reply with tables: its text and its tables, one under the other
                    LinearLayout col = new LinearLayout(windowContext);
                    col.setOrientation(LinearLayout.VERTICAL);
                    for (String[] part : parts) {
                        boolean table = "table".equals(part[0]);
                        boolean quote = "quote".equals(part[0]);
                        boolean math = "math".equals(part[0]);
                        // a long press on a table or a formula copies it as written, as in the app's chat
                        View pv = table ? Ui.tableView(windowContext, part[1], this::collapse, cell -> {
                            Ui.linkifyForService(cell, this::collapse);
                            copyOnLongPress(cell, part[1]);
                        }) : quote ? Ui.quoteBox(windowContext, replyText(part[1]), part[1], () -> android.widget.Toast
                                .makeText(svc, R.string.chat_copied, android.widget.Toast.LENGTH_SHORT).show())
                                : math ? Ui.mathBlock(windowContext, part[1], part[2], f -> copyOnLongPress(f, part[1]))
                                : replyText(part[1]);
                        // its text copies the whole reply, as one without tables does (no selection in an overlay)
                        if (!table && !math) copyOnLongPress(quote ? ((android.view.ViewGroup) pv).getChildAt(0) : pv, text);
                        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(table
                                ? LinearLayout.LayoutParams.WRAP_CONTENT : LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        if (col.getChildCount() > 0) pp.topMargin = dp(10);
                        if (table || math) pp.setMarginStart(dp(4));
                        col.addView(pv, pp);
                    }
                    v = col;
                }
                copyOnLongPress(v, text); // a long press copies the reply, as before the icons below
                // under it, as in the app's chat: copy all of it, read it aloud, quote it, fork the chat from here
                LinearLayout whole = Ui.column(windowContext);
                whole.addView(v, Ui.full());
                final Sessions.Session ses = renderedFor;
                LinearLayout.LayoutParams ap = Ui.wrap();
                ap.topMargin = -dp(8); // (the icons' 44dp reach up under the text, as there)
                whole.addView(Ui.replyActions(windowContext, text, () -> toast(svc.getString(R.string.bubble_copied)),
                        () -> quoteIntoBox(text), m != null && ses != null && ses.parent.isEmpty() ? () -> fork(ses, m) : null), ap);
                v = whole;
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                p.topMargin = dp(14);
                break;
            }
            case NOTE: { // something that changed in the chat itself (its agent), not a step of a run
                TextView tv = Ui.text(windowContext, text, 12, Ui.MUTED);
                tv.setGravity(Gravity.CENTER);
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = tv;
                break;
            }
            default: { // ERROR
                LinearLayout r = new LinearLayout(windowContext);
                r.setGravity(Gravity.TOP);
                r.addView(Ui.icon(windowContext, R.drawable.ms_error, Ui.ERR, 18));
                TextView tv = Ui.text(windowContext, text, 13, Ui.ERR);
                tv.setPaddingRelative(dp(8), 0, 0, 0);
                r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = r;
            }
        }
        if (kind != Kind.USER) copyOnLongPress(v, text); // (the user's has its menu)
        add(into, v, p);
        if (into == messages) followEnd(); // (the oldest ones go then: removed above a reader, they moved the text being read)
        return v;
    }

    /**
     * What the user wrote, in the chat screen's bubble (Ui.userBubble): its Markdown and formulas, a quote it starts
     * with in a box over it. As wide as the panel lets it (the panel isn't measured while folded).
     */
    private View userBubble(String text) {
        return Ui.userBubble(windowContext, text, 0, this::collapse, tv -> Ui.linkifyForService(tv, this::collapse));
    }

    /**
     * A long press on the user's message: what the chat screen's sheet offers (ChatActivity.messageItems; Edit there
     * only), as a row under the message, since the bubble can't show a dialog. It goes on a pick or the next tap
     * elsewhere.
     */
    private void messageMenuOnLongPress(View v, final Sessions.Session ses, final Sessions.Msg m) {
        v.setOnLongClickListener(x -> {
            closeMessageMenu();
            java.util.List<Object[]> items = ChatActivity.messageItems(svc, hub, ses, m, input,
                    () -> toast(svc.getString(R.string.bubble_copied)), () -> quoteIntoBox(m.text), null,
                    () -> fork(ses, m));
            View block = v; // (under the whole message: its files, its "edited" mark)
            while (block.getParent() instanceof View && block.getParent() != messages) block = (View) block.getParent();
            if (items.isEmpty() || block.getParent() != messages) return false;
            LinearLayout row = new FitRow(windowContext, dp(6)); // (stacked when they don't fit)
            row.setGravity(Gravity.END);
            for (Object[] it : items) {
                Button b = smallButton(svc.getString((Integer) it[1]), y -> {
                    closeMessageMenu();
                    ((Runnable) it[2]).run();
                });
                b.setTextColor(Ui.TEXT); // (as the sheet's items)
                android.graphics.drawable.Drawable icon = svc.getDrawable((Integer) it[0]).mutate();
                icon.setTint(Ui.TEXT);
                icon.setBounds(0, 0, dp(16), dp(16));
                b.setCompoundDrawablesRelative(icon, null, null, null);
                b.setCompoundDrawablePadding(dp(6));
                row.addView(b);
            }
            LinearLayout.LayoutParams rp = Ui.full();
            rp.topMargin = dp(6);
            messages.addView(row, messages.indexOfChild(block) + 1, rp);
            messageMenu = row;
            return true;
        });
    }

    /** The row a long-pressed message shows (null: none), and the one a touch began outside of. */
    private View messageMenu, menuLeft;
    private float menuDownX, menuDownY;

    private void closeMessageMenu() {
        if (messageMenu != null && messageMenu.getParent() != null) ((android.view.ViewGroup) messageMenu.getParent()).removeView(messageMenu);
        messageMenu = menuLeft = null;
    }

    /** The panel's touches: a tap that began outside the message menu's row takes it away once it's done. */
    private void menuTouch(MotionEvent e, boolean done) {
        if (!done && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            menuLeft = messageMenu != null && !touches(messageMenu, e) ? messageMenu : null;
            menuDownX = e.getRawX();
            menuDownY = e.getRawY();
        } else if (done && e.getActionMasked() == MotionEvent.ACTION_UP && menuLeft != null && menuLeft == messageMenu) {
            int slop = ViewConfiguration.get(svc).getScaledTouchSlop(); // (a scroll keeps it)
            if (Math.abs(e.getRawX() - menuDownX) < slop && Math.abs(e.getRawY() - menuDownY) < slop) closeMessageMenu();
        }
    }

    private static boolean touches(View v, MotionEvent e) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return e.getRawX() >= at[0] && e.getRawX() < at[0] + v.getWidth() && e.getRawY() >= at[1] && e.getRawY() < at[1] + v.getHeight();
    }

    /** A reply's text (or the text between its tables): Markdown, links tappable, a long press copies it. */
    private TextView replyText(String text) {
        TextView tv = Ui.text(windowContext, text, 15, Ui.TEXT);
        CharSequence md = Ui.markdown(text, this::collapse); // **bold**, lists, `code`, [text](url) as a link…
        tv.setText(md);
        tv.setLineSpacing(0, 1.25f);
        tv.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        Ui.linkifyForService(tv, this::collapse);
        MathRender.track(tv); // formulas, drawn as the engine has them (issue #110)
        copyOnLongPress(tv, Ui.linkCopy(md, 0, md.length())); // as shown, links as "text (address)"
        return tv;
    }

    private ImageButton paste;

    /** Show Paste while the field is focused and text is copied (the clipboard is only readable then). */
    private void updatePaste() {
        ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
        android.content.ClipDescription d = input.hasFocus() ? cm.getPrimaryClipDescription() : null;
        boolean can = d != null && (d.hasMimeType("text/*") || d.hasMimeType("text/uri-list") || d.hasMimeType("image/*"));
        paste.setVisibility(can ? View.VISIBLE : View.GONE);
    }

    private void pasteClip() {
        ClipData clip = svc.getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        // a copied screenshot or photo is attached, not pasted as its address
        java.util.List<android.net.Uri> images = new java.util.ArrayList<>();
        for (int i = 0; i < clip.getItemCount(); i++) {
            android.net.Uri u = clip.getItemAt(i).getUri();
            if (u != null && RichEditText.isImage(svc, u, clip.getDescription())) images.add(u);
        }
        if (!images.isEmpty()) {
            pasteImages(images, () -> { });
            return;
        }
        CharSequence t = clip.getItemAt(0).coerceToText(svc);
        if (t == null || t.length() == 0) return;
        int a = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
        int b = Math.max(0, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
        input.getText().replace(a, b, t);
        input.setSelection(a + t.length());
    }

    /**
     * Images pasted here, or picked in the keyboard's clipboard: copied into Buddy's storage, then the chat opens in
     * the app with them attached and the draft kept, to check or remove them before sending (issue #6).
     */
    private void pasteImages(java.util.List<android.net.Uri> uris, Runnable done) {
        toast(uris.size() == 1 ? svc.getString(R.string.chat_adding)
                : svc.getResources().getQuantityString(R.plurals.chat_adding_files, uris.size(), uris.size()));
        new Thread(() -> {
            java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            String err = null;
            for (android.net.Uri u : uris) {
                try {
                    ids.add(Attachments.importUri(svc, u));
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            final String error = err;
            input.post(() -> {
                done.run();
                if (error != null) toast(error);
                if (!ids.isEmpty()) openInApp(false, ids);
            });
        }).start();
    }

    private void copyOnLongPress(View v, String text) {
        copyOnLongPress(v, () -> text);
    }

    private void copyOnLongPress(View v, java.util.function.Supplier<String> text) {
        v.setOnLongClickListener(x -> {
            ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Buddy", text.get()));
            toast(svc.getString(R.string.bubble_copied));
            return true;
        });
    }

    /** At (about) the end of the chat, where new messages show: set as the user scrolls. */
    private boolean pinned = true;
    /** When the user last sent a message from the bubble: that one shows, wherever they were reading. */
    private long sentAt;

    /** A new message or step: the chat follows it only while the user is at its end. */
    private void followEnd() {
        if (pinned) scrollToEnd();
    }

    private void scrollToEnd() {
        pinned = true;
        // the oldest go: none is being read. "Show earlier messages" stays over the rest (and comes, to bring them back);
        // not into a turn that still changes (its steps would fold into a card no longer there)
        int keep = messages.getChildCount() > 0 && messages.getChildAt(0) == earlier ? 1 : 0;
        boolean cut = false;
        while (messages.getChildCount() > Sessions.PAGE + keep && !turns.holds(messages.getChildAt(keep))) {
            messages.removeViewAt(keep);
            cut = true;
        }
        if (cut) {
            shownBack = Sessions.PAGE;
            if (keep == 0) {
                earlier = ChatActivity.earlierRow(svc, R.string.chat_earlier);
                earlier.setOnClickListener(v -> showEarlier());
                messages.addView(earlier, 0, Ui.full());
            }
        }
        // a jump, not fullScroll's animation: its frames on the way read as "scrolled up" and unpinned the chat
        scroll.post(() -> scroll.scrollTo(0, messages.getHeight()));
    }

    private TextView subtitle;
    private View modelChip;
    /** The Linux tools chip under the title, on or off as on the chat screen. */
    private LinearLayout linuxTag;
    private LinearLayout bgChip;
    private LinearLayout approvals;
    /** -1 not asked yet, 0 not set up, 1 paired but its helper isn't running, 2 connected (as in ChatActivity). */
    private volatile int bgState = -1;
    private long bgCheckedAt;

    private void checkBackground(boolean now) {
        long t = SystemClock.elapsedRealtime();
        if (!now && t - bgCheckedAt < 4000) return;
        bgCheckedAt = t;
        new Thread(() -> {
            int st = !Background.setUp(svc) ? 0 : Background.alive(svc) ? 2 : 1;
            svc.runOnMain(() -> {
                bgState = st;
                paintBackgroundChip();
            });
        }).start();
    }

    private void paintBackgroundChip() {
        if (bgChip == null) return;
        Sessions.Session ses = sessions.current;
        boolean on = ses != null && ses.background && bgState != 0;
        bgChip.getChildAt(0).setBackground(Ui.oval(bgState == 2 ? Ui.OK : bgState == 1 ? Ui.ERR : Ui.MUTED));
        ((ImageView) bgChip.getChildAt(1)).setImageTintList(android.content.res.ColorStateList.valueOf(on ? Ui.ACCENT_TEXT : Ui.MUTED));
        bgChip.setBackground(Ui.rounded(windowContext, on ? Ui.ACCENT_SOFT : Ui.CARD, 14));
        bgChip.setContentDescription(svc.getString(R.string.background_title) + ": " + svc.getString(
                bgState == 2 ? R.string.chat_bg_connected : bgState == 1 ? R.string.chat_bg_disconnected
                        : bgState == 0 ? R.string.chat_bg_not_set_up : R.string.chat_bg_checking));
    }

    /**
     * Opens the chat with its Background mode sheet, which connects by itself when the helper isn't running (connecting
     * may walk Settings, which can't happen under the open bubble).
     */
    private void backgroundChipTapped() {
        openBackgroundSheet();
    }

    private void openBackgroundSheet() {
        openChatSheet("background");
    }

    /**
     * The chat's own screen, with one of its sheets open (ChatActivity reads the extra): "background", "approvals",
     * "linux", "later".
     */
    private void openChatSheet(String sheet) {
        openChatSheet(sheet, null);
    }

    /** which: the one it is about (a message scheduled for later), or null. */
    private void openChatSheet(String sheet, String which) {
        if (sessions.current == null) return;
        android.content.Intent i = new android.content.Intent(svc, ChatActivity.class).putExtra("id", sessions.current.id);
        if (which == null) i.putExtra(sheet, true);
        else i.putExtra(sheet, which);
        startOnHost(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
        collapse();
    }

    private StatusLine strip;
    private Button nextBtn;
    private EngineUi.ChatCard engineCard;

    /** The strip's own clock while the panel shows a chat at work: its time and the engine's progress move on. */
    private final Runnable stripTick = () -> {
        if (stripShows()) paintStrip();
    };

    /** A small header icon (20dp glyph; 40dp wide so the title keeps its room, 48dp high), in the app's muted style. */
    private android.widget.ImageButton toolIcon(int icon, String description, int tint, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(windowContext, icon, description, tint);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPaddingRelative(dp(10), dp(14), dp(10), dp(14));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(48)));
        b.setOnClickListener(l);
        return b;
    }

    private android.widget.ImageButton panelIcon(int icon, String description, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(windowContext, icon, description, Ui.MUTED);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        b.setOnClickListener(l);
        return b;
    }

    private Button smallButton(String label, View.OnClickListener l) {
        Button b = new Button(windowContext);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Ui.MUTED);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPaddingRelative(dp(10), dp(6), dp(10), dp(6));
        b.setBackground(rounded(Ui.CARD, 12, 0, 0));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMarginStart(dp(6));
        b.setLayoutParams(p);
        return b;
    }

    private Button actionButton(String label, int color) {
        Button b = new Button(windowContext);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(color == Ui.ACCENT ? Ui.ON_ACCENT : Ui.TEXT);
        b.setTypeface(Ui.sans(windowContext, 600));
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(rounded(color, 14, 0, 0));
        return b;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private Rect screen() {
        return wm.getCurrentWindowMetrics().getBounds();
    }

    /** Navigation with Back/Home/Recents buttons (3- or 2-button), not gestures: the bar is a full button row. */
    private boolean navButtons() {
        android.graphics.Insets nav = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars());
        return Math.max(nav.bottom, Math.max(nav.left, nav.right)) >= dp(40);
    }

    /** The screen without the status bar (or camera cutout) and the navigation bar, wherever they are. */
    private Rect usable() {
        android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
        android.graphics.Insets in = m.getWindowInsets().getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
        Rect r = new Rect(m.getBounds());
        r.left += in.left;
        r.top += in.top;
        r.right -= in.right;
        r.bottom -= in.bottom;
        return r;
    }

    private int dp(int v) {
        return Math.round(v * windowContext.getResources().getDisplayMetrics().density);
    }

    private static String clip(String s, int n) {
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n - 1) + "…" : s;
    }

    private void vibrate(long ms) {
        try {
            if (vibrator != null) vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        Toast.makeText(svc, s, Toast.LENGTH_SHORT).show();
    }

    /** Drags the collapsed bubble; a tap without movement expands it. */
    private final class DragListener implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(windowContext).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, menu;
        /** This touch closed the open menu, here or as a touch outside the menu's window: lifted, it does nothing more. */
        private boolean closedMenu;
        private final Runnable hold = () -> {
            holdRing.cancel();
            if (locked) return; // (up on the lock screen only while it listens, issue #160: no menu there)
            menu = true;
            openMenu();
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    menu = false;
                    closedMenu = menuOpen || menuClosedAt >= e.getEventTime();
                    if (radial.isOpen()) radial.close(true);
                    face.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    holdRing.begin(ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (menu) { // held: slide onto an action
                        radial.hover(e.getRawX(), e.getRawY());
                        return true;
                    }
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        face.removeCallbacks(hold);
                        holdRing.cancel();
                        dragging = true;
                        // Switch to left-anchored coordinates for free dragging. On the right the bubble is laid out
                        // mirrored (face at the window's right end, the status line to its left); unmirrored, the face
                        // sits at the left end. The window is placed so the face stays under the finger: with the
                        // status line showing, it used to jump left by that line's width.
                        int[] loc = new int[2];
                        face.getLocationOnScreen(loc);
                        int[] rootLoc = new int[2];
                        root.getLocationOnScreen(rootLoc);
                        boolean mirrored = collapsed.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        int faceLeft = loc[0] - rootLoc[0];
                        if (mirrored) faceLeft = Math.max(0, root.getWidth() - faceLeft - face.getWidth());
                        lp.gravity = Gravity.TOP | (externalHost() ? Gravity.LEFT : Gravity.START);
                        collapsed.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                        // where the face's centre is relative to the window position, in screen pixels
                        faceOffX = faceLeft + face.getWidth() / 2;
                        faceOffY = loc[1] - rootLoc[1] + face.getHeight() / 2;
                        if (!externalHost()) startX = loc[0] - faceLeft;
                        lpToScreenY = rootLoc[1] - startY; // window y vs screen y (status bar, insets)
                        if (windowAnim != null) windowAnim.cancel();
                        showFace(R.drawable.bubble_face_fired);
                        ((View) face.getParent()).animate().scaleX(1.14f).scaleY(1.14f)
                                .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
                    }
                    if (dragging) {
                        int x = startX + (int) dx, y = startY + (int) dy;
                        showDismissTarget(true);
                        boolean wasOver = overTarget;
                        if (overDismiss(x, y)) {
                            // elastic snap onto the target, like chat heads
                            if (!wasOver) {
                                int[] t = targetCenter();
                                animateWindowTo(t[0] - faceOffX, t[1] - faceOffY - lpToScreenY, 200,
                                        new OvershootInterpolator(2.4f), null);
                            }
                            feedArcs();
                            return true;
                        }
                        if (wasOver && windowAnim != null) windowAnim.cancel();
                        lp.x = x;
                        lp.y = y;
                        wm.updateViewLayout(root, lp);
                        followWaves();
                        feedArcs();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) {
                        radial.release();
                        return true;
                    }
                    if (closedMenu && !dragging) return true;
                    if ((noteListening || talkListening) && !dragging) { // dictating: a tap ends it
                        Voice.finishListening();
                        return true;
                    }
                    if (dragging) {
                        ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        if (overTarget) {
                            endArcs(true);
                            dismissToNotification();
                            return true;
                        }
                        endArcs(false);
                        showDismissTarget(false);
                        setWorking(!svc.paused() && (running || controlling), true);
                        if (externalHost()) {
                            if (windowAnim != null) windowAnim.cancel();
                            Rect bounds = usable();
                            saveExternalPosition(
                                    DesktopBubbleLayout.clamp(lp.x, dp(6), bounds.width() - dp(86)),
                                    DesktopBubbleLayout.clamp(lp.y, dp(6), bounds.height() - dp(86)));
                            applyCollapsedParams();
                            wm.updateViewLayout(root, lp);
                            followWaves();
                            updateThumb();
                            return true;
                        }
                        // fling to the nearest edge with a little bounce
                        final boolean right = lp.x + faceOffX > screen().width() / 2;
                        // on the right it is mirrored again at the end: the window goes where the face will be then,
                        // whatever else (the status line) makes it wider than the face
                        int edgeX = right ? screen().width() - dp(6) - 2 * faceOffX : dp(6);
                        final int y = Math.max(dp(40), Math.min(lp.y, screen().height() - dp(160)));
                        animateWindowTo(edgeX, y, 340, new OvershootInterpolator(1.4f), () -> {
                            Prefs.saveBubblePos(svc, right ? 1 : 0, lp.y);
                            applyCollapsedParams();
                            wm.updateViewLayout(root, lp);
                            followWaves();
                            updateThumb();
                        });
                    } else {
                        maybeTip();
                        // the user's choice: talk (listen with the chat closed, waves under the bubble, then send),
                        // the chat in the app, or the panel; a waiting card always opens the panel
                        String action = Prefs.tapAction(svc);
                        if (pendingConfirm != null) expand();
                        else if ("talk".equals(action) && hub.runningCount() == 0 && !CodexLive.on()) talk(false);
                        else {
                            selectStatusChat();
                            if ("app".equals(action)) openInApp(false);
                            else expand();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) return true;
                    endArcs(false);
                    showDismissTarget(false);
                    setWorking(!svc.paused() && (running || controlling), true);
                    return true;
                default:
                    return false;
            }
        }
    }
}
