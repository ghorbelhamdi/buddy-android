package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/** What the full Buddy has on top of the core: see Edition.full(). */
final class FullFeaturesImpl implements FullFeatures {
    private final Sideload sideload = new FullSideload();
    private final BackgroundMode background = new FullBackground();

    @Override
    public Sideload sideload() {
        return sideload;
    }

    @Override
    public BackgroundMode background() {
        return background;
    }

    @Override
    public void runStarted(String chat) {
        Routines.runStarted(chat);
    }

    @Override
    public void settingsRows(SetupActivity a, String place, LinearLayout into) {
        FullSettings.rows(a, place, into);
    }

    @Override
    public String settingsLine(Context c, String page) {
        return FullSettings.line(c, page);
    }

    @Override
    public SetupActivity.Step accessStep(SetupActivity a) {
        return FullSettings.accessStep(a);
    }

    @Override
    public boolean onboardingPage(OnboardingActivity a, int step, boolean done) {
        return FullOnboarding.page(a, step, done);
    }

    @Override
    public void phoneControl(Activity a, boolean on) {
        PhoneControl.set(a, on);
    }

    @Override
    public String[] extraPermissions(Context c) {
        boolean there = FullUi.accessibilitySettings().resolveActivity(c.getPackageManager()) != null;
        return there ? new String[]{SetupState.A11Y} : new String[0];
    }

    @Override
    public void disclose(Activity a, Runnable open, Runnable declined) {
        FullUi.discloseAccessibility(a, open, declined);
    }

    @Override
    public void openAccessibility(Activity a, Runnable declined) {
        FullUi.openAccessibilitySettings(a, declined);
    }

    @Override
    public void shortcut(ShortcutActivity a, Intent in) {
        FullUi.shortcut(a, in);
    }

    @Override
    public String accessText(Context c, int place) {
        switch (place) {
            case ACCESS_RUN: // (switched on but not running, or switched off in Android's settings)
                return c.getString(SetupState.accessibilityEnabled(c) ? R.string.hub_accessibility_dead
                        : R.string.hub_accessibility_off);
            case ACCESS_LOG:
                return c.getString(R.string.rules_log_no_service);
            case ACCESS_HEADER:
                return c.getString(R.string.main_setup_next_accessibility);
            case ACCESS_PICTURE:
                return c.getString(R.string.routines_need_access);
            case ACCESS_STEP:
                return c.getString(R.string.setup_step_name_a11y);
            case ACCESS_NAME:
                return c.getString(R.string.check_a11y);
            default: // a place nothing was written for, rather than a text that is quietly wrong
                throw new IllegalArgumentException("place " + place);
        }
    }

    /** Phone control is on and its service isn't running, or the user switched phone control off. */
    @Override
    public String screenOff(Context c) {
        return Prefs.accessWanted(c) ? c.getString(R.string.hub_accessibility_dead)
                : c.getString(R.string.phone_control_off);
    }

    @Override
    public ChatExtras chatExtras(ChatActivity a, ChatHub hub, Sessions.Session ses) {
        return new FullChatUi(a, hub, ses);
    }

    @Override
    public void teamApps(Activity a, LinearLayout box, Team team, boolean known, Runnable changed) {
        FullChatUi.teamApps(a, box, team, known, changed);
    }

    @Override
    public String teamTabs(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box, Runnable changed) {
        return FullChatUi.teamTabs(a, hub, ses, box, changed);
    }

    @Override
    public void memberScreen(Context c, String chat, LinearLayout card) {
        FullChatUi.memberScreen(c, chat, card);
    }

    @Override
    public void teamClosed() {
        FullChatUi.teamClosed();
    }

    @Override
    public OutsideScreens outsideScreens(Activity a) {
        return new FullChatUi.Outside(a);
    }

    @Override
    public void openSteps(Activity a, String chat) {
        a.startActivity(new Intent(a, StepsActivity.class).putExtra("id", chat));
    }

    @Override
    public void chatDeleted(String chat) {
        Routines.forget(chat);
        ProjectsUi.chatDeleted(BuddyApp.context(), chat);
    }

    @Override
    public android.view.View projectsShortcut(Activity a) {
        return ProjectsUi.shortcut(a);
    }

    @Override
    public void projectMenuRow(Activity a, Sessions.Session ses, LinearLayout into, android.app.Dialog[] sheet) {
        ProjectsUi.projectMenuRow(a, ses, into, sheet);
    }

    @Override
    public void assignToProject(String projectId, String chatId) {
        ProjectsUi.assignInBackground(BuddyApp.context(), projectId, chatId);
    }

    /** WakeActivity. Buddy's accessibility service lets it start an activity from the background. */
    @Override
    public void wakeForTask(Context c) {
        try {
            c.startActivity(new Intent(c, WakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS));
        } catch (Exception ignored) { // the notification still asks the user to unlock
        }
    }

    @Override
    public void wakeOver() {
        WakeActivity.close();
    }

    @Override
    public boolean checkRows(CheckActivity a, String place, List<CheckActivity.Result> into) {
        return FullChatUi.checkRows(a, place, into);
    }

    @Override
    public void webSections(WebSettings page, String place, Sessions.Session chat) throws Exception {
        FullWebSettings.rows(page, place, chat);
    }

    @Override
    public int[] webLabels() {
        return FullWebSettings.LABELS;
    }

    @Override
    public JSONArray webRoutines(Context c) throws JSONException {
        return FullWebSettings.routines(c);
    }

    @Override
    public String webRoutine(Context c, JSONObject in) {
        return FullWebSettings.routine(c, in);
    }
}
