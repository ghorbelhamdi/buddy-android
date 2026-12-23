package app.buddy.assistant;

import org.json.JSONObject;

/** See teameffort-test.sh. */
public final class TeamEffortTest {
    private static int failed, checked;

    private static void is(String what, Object got, Object want) {
        checked++;
        if (want == null ? got == null : want.equals(got)) return;
        failed++;
        System.out.println("FAILED " + what + ": got " + got + ", want " + want);
    }

    private static final String[][] ALL = {{"", "Auto"}, {"low", "Low"}, {"high", "High"}}, FEW = {{"", "Auto"}, {"low", "Low"}};

    private static String again(String effort) throws Exception {
        JSONObject o = new JSONObject().put("model", "m");
        TeamEffort.save(o, effort);
        return TeamEffort.load(JSONObject.parse(o.toString()));
    }

    public static void main(String[] args) throws Exception {
        // saved and read again
        is("never picked", again(null), null);
        is("Auto", again(""), "");
        is("a level", again("high"), "high");
        JSONObject o = new JSONObject().put("model", "m");
        TeamEffort.save(o, null);
        is("never picked writes nothing", o.toString(), "{\"model\":\"m\"}");
        is("a team from before", TeamEffort.load(JSONObject.parse("{\"model\":\"m\"}")), null);
        is("null from the page", TeamEffort.load(JSONObject.parse("{\"effort\":null}")), null);

        // another model
        is("a level both have", TeamEffort.keep("low", FEW), "low");
        is("a level the new one lacks", TeamEffort.keep("high", FEW), null);
        is("a model without levels", TeamEffort.keep("high", null), null);
        is("Auto stays", TeamEffort.keep("", FEW), "");
        is("Auto stays without levels", TeamEffort.keep("", null), "");
        is("never picked stays so", TeamEffort.keep(null, ALL), null);

        // what the page may send
        is("a known level", TeamEffort.has("high", ALL), true);
        is("an unknown level", TeamEffort.has("extreme", ALL), false);
        is("a level for a model without any", TeamEffort.has("low", null), false);
        is("Auto for any model", TeamEffort.has("", null), true);

        // what a member works on
        is("the leader's, on its agent and model", TeamEffort.of(null, null, true, "high"), "high");
        is("Auto on another", TeamEffort.of(null, null, false, "high"), "");
        is("its own over the leader's", TeamEffort.of("low", null, true, "high"), "low");
        is("Auto picked, not the leader's", TeamEffort.of("", null, true, "high"), "");
        is("its chat's once it has one", TeamEffort.of(null, "low", true, "high"), "low");
        is("its chat's Auto once it has one", TeamEffort.of(null, "", true, "high"), "");
        is("its own over its chat's", TeamEffort.of("high", "low", false, ""), "high");

        System.out.println(checked + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
