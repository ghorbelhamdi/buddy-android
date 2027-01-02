package app.buddy.assistant;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** tools/hindsight-test.sh */
public final class HindsightTest {
    private static int checks, failed;

    private static void check(String what, Object got, Object want) {
        checks++;
        if (String.valueOf(want).equals(String.valueOf(got))) return;
        failed++;
        System.out.println("FAILED " + what + "\n  got  " + got + "\n  want " + want);
    }

    public static void main(String[] a) throws Exception {
        for (String s : new String[]{"buddy", "my-bank_2", "a.b", "A"}) check("bank " + s, HindsightWire.bankOk(s), true);
        for (String s : new String[]{"", "a/b", "..", "a..b", "-a", "a b", "a?b", "ä"}) check("bank " + s, HindsightWire.bankOk(s), false);
        check("address", HindsightWire.memories("http://nas:8888//", "buddy"), "http://nas:8888/v1/default/banks/buddy/memories");
        // what is asked and saved
        JSONObject q = new JSONObject(HindsightWire.recall("  What does Ana like?  ", 400, "2026-01-02T03:04:05Z"));
        check("query", q.getString("query") + q.getInt("max_tokens") + q.getString("budget"), "What does Ana like?400low");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 500; i++) big.append("word ");
        check("a long query is cut", new JSONObject(HindsightWire.recall(big.toString(), 1, "")).getString("query").length() <= 1400, true);
        check("a long query in Japanese is cut sooner", HindsightWire.query(big.toString().replaceAll(".", "猫")).length(), 301);
        check("a short one isn't", HindsightWire.query("猫が好き"), "猫が好き");
        JSONObject r = new JSONObject(HindsightWire.retain("id-1", "text", "2026-01-02T03:04:05Z", "ctx"));
        check("retain", r.getBoolean("async") + r.getString("operation_id") + r.getJSONArray("items").getJSONObject(0).getString("content"), "trueid-1text");
        // a turn
        check("turn", HindsightWire.turn(Arrays.asList("Hi", "", "I moved to Lyon"), "Noted."), "User: Hi\nUser: I moved to Lyon\nAssistant: Noted.");
        check("only a secret: no turn", HindsightWire.turn(Collections.singletonList("my password is hunter2"), "I won't keep it."), "");
        check("a secret's line goes, the rest stays", HindsightWire.turn(Collections.singletonList("I like tea\nThe PIN is 1234"), "Your PIN: 1234\nTea it is."), "User: I like tea\nAssistant: Tea it is.");
        check("no answer", HindsightWire.turn(Collections.singletonList("Hello"), null), "User: Hello");
        // secrets
        for (String s : new String[]{"Password: x", "mot de passe abc", "the api key is here", "sk-abcdefghijklmnop", "ghp_abcdefghijklmnopqrstuvwx", "AKIAABCDEFGHIJKLMNOP",
                "your code is 482913", "Your OTP: 1234", "card 4111 1111 1111 1111", "4111111111111111", "Zx81kd02Lmq93hfy27Gbw01pQ", "验证码 482913", "пароль 12"})
            check("secret: " + s, HindsightWire.secret(s), true);
        for (String s : new String[]{"I like tea", "Meet at 14:30 on 2026-03-04", "My number is 0612345678", "https://example.com/watch/abcdefghijklmnopqrstuvwxyz0123456789",
                "The spinning class costs 1200", "Donaudampfschifffahrtsgesellschaft", "I passed my exam"})
            check("no secret: " + s, HindsightWire.secret(s), false);
        check("a key's block", HindsightWire.clean("before\n-----BEGIN PRIVATE KEY-----\nabc\ndef\n-----END PRIVATE KEY-----\nafter"), "before\n\nafter");
        check("a key's block with no end", HindsightWire.clean("before\n-----BEGIN PRIVATE KEY-----\nabc\ndef"), "before");
        check("the line after a secret's name", HindsightWire.clean("Hi\nMy wifi password:\n\nhunter2\nI like tea"), "Hi\n\nI like tea");
        check("the line after its name alone", HindsightWire.clean("wifi password\nhunter2\nbye"), "bye");
        check("not after a whole one", HindsightWire.clean("The password is x\nI like tea"), "I like tea");
        check("clean null", HindsightWire.clean(null), "");
        check("clip keeps a pair whole", HindsightWire.clip("ab\ud83d\ude00cd", 3), "ab…");
        // what comes back
        List<HindsightWire.Fact> f = HindsightWire.facts("{\"results\":[{\"id\":\"1\",\"text\":\"Ana  likes\\ntea\",\"occurred_start\":\"2026-01-02T00:00:00Z\"},"
                + "{\"id\":\"2\",\"text\":\"B\",\"occurred_start\":null,\"mentioned_at\":null},{\"id\":\"3\",\"text\":\" \"},null,{\"text\":\"C\",\"mentioned_at\":\"2025-05-06\"}]}");
        Set<String> given = new HashSet<>();
        check("lines", HindsightWire.lines(f, given, 1000), "- 2026-01-02: Ana likes tea\n- B\n- 2025-05-06: C");
        check("given once", HindsightWire.lines(f, given, 1000), "- 2025-05-06: C");
        check("what doesn't fit isn't given", HindsightWire.lines(f, given = new HashSet<>(), 5) + given, "- B[2]");
        check("nothing", HindsightWire.facts("{}").size() + HindsightWire.facts("{\"results\":null}").size(), 0);
        System.out.println(checks + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
