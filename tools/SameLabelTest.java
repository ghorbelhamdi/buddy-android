package app.buddy.assistant;

/** Checks SameLabel on a computer: tools/same-label-test.sh. */
public class SameLabelTest {
    static int bad, n;

    /** After a card that was open for so many seconds: is it still the same button? */
    static void is(boolean want, String was, String now, double seconds) {
        n++;
        if (SameLabel.same(was, now, (long) (seconds * 1000)) == want) return;
        bad++;
        System.out.println("FAIL “" + was + "” to “" + now + "” in " + seconds + " s: " + (want ? "the same" : "another") + " button expected");
    }

    static void same(String was, String now, double seconds) {
        is(true, was, now, seconds);
    }

    static void other(String was, String now, double seconds) {
        is(false, was, now, seconds);
    }

    /** Another button however long the card was open: a number that isn't a time never gets by. */
    static void never(String was, String now) {
        for (int s = 0; s <= 900; s++) {
            is(false, was, now, s);
            is(false, now, was, s);
        }
    }

    static void number(String s, boolean want) {
        n++;
        if (SameLabel.hasNumber(s) == want) return;
        bad++;
        System.out.println("FAIL a number in “" + s + "”: " + want + " expected");
    }

    public static void main(String[] a) {
        // what stays
        same("com.shop|Send", "com.shop|Send", 20);
        same("com.shop|Send 50", "com.shop|Send 50", 600);
        same(null, null, 5);
        same("", "", 5);
        other(null, "x|Send", 5);
        other("x|Send", null, 5);
        never("x|Send", "x|Delete");
        never("x|Send", "y|Send");
        never("x|Send", "x|Send 50");

        // amounts, prices and counts, in several writings
        never("Send 50", "Send 900");
        never("Send 50", "Send 5");
        never("Send 50", "Send 51");
        never("Pay 50 EUR", "Pay 900 EUR");
        never("Pay 50 €", "Pay 49 €");
        never("Pay €50", "Pay €60");
        never("Pay $50.00", "Pay $50.10");
        never("Pay 1.299,00", "Pay 1.399,00");
        never("Pay 1.299,00", "Pay 1.299,50");
        never("Pay 1.299,00", "Pay 11.299,00");
        never("Pay 1 299,00 €", "Pay 2 299,00 €");
        never("Pay 1\u202f299,00 €", "Pay 1\u202f300,00 €");
        never("Pay 1,299.00", "Pay 1299.00.0");
        never("Pagar R$ 12,31", "Pagar R$ 12,41");
        never("إرسال ٥٠ ريال", "إرسال ٩٠٠ ريال");
        never("إرسال ٥٠", "إرسال ٥١");
        never("₹५० भेजें", "₹९०० भेजें");
        never("支払う 1,000円", "支払う 9,000円");
        never("支付 ￥50", "支付 ￥900");
        never("Pay ½", "Pay ¼");
        never("Send \ud835\udfd3", "Send \ud835\udfd4"); // digits beyond 16 bits
        never("Send (3)", "Send (4)");
        never("Send (3)", "Send (300)");
        never("Send (3)", "Send");
        never("Buy 2 items", "Buy 3 items");
        never("Delete 1 photo", "Delete 11 photos");
        never("Send to +49 170 1234567", "Send to +49 170 1234568");
        never("Send 0.5 BTC", "Send 0.6 BTC");
        // the amount beside the word, on a line of its own, and past where a card cuts a label
        never("x|Pay\nPay\n50 €", "x|Pay\nPay\n900 €");
        never("x|Pay\n50\ns", "x|Pay\n40\ns");
        never("Pay for everything in the basket now, all of it: 50 €", "Pay for everything in the basket now, all of it: 900 €");

        // numbers that only look like a time
        never("Pay in 4", "Pay in 3");
        never("Skip in 5", "Skip in 4");
        never("Rent 30 min", "Rent 60 min");
        never("Rent 30 m", "Rent 29 m");
        never("Pay in 30 days", "Pay in 29 days");
        never("Skicka 50 SEK", "Skicka 40 SEK");
        never("Skicka 50 sek", "Skicka 40 sek");
        never("Send 50 S$", "Send 40 S$");
        never("Send 50 s$", "Send 40 s$");
        never("Buy 50 shares", "Buy 40 shares");
        never("Отправить 50 сом", "Отправить 40 сом");
        never("Pay 1.050 s", "Pay 1.040 s");
        never("Pay 1050 s", "Pay 1040 s");
        never("Pay €50 s", "Pay €40 s");
        never("Pay 12:311", "Pay 12:312");
        never("Pay 12:31,50", "Pay 12:32,50");
        never("Pay 1.12:31", "Pay 1.12:32");

        // a countdown, by as much as the wait
        same("Resend in 29 s", "Resend in 17 s", 12);
        same("Resend in 29 s", "Resend in 16 s", 11.6);
        same("Resend in 29s", "Resend in 9s", 20);
        same("Resend in 100 sec", "Resend in 99 sec", 1);
        same("Resend in 2 seconds", "Resend in 1 second", 1);
        same("Erneut senden in 29 Sekunden", "Erneut senden in 19 Sekunden", 10);
        same("Renvoyer dans 29\u00a0secondes", "Renvoyer dans 19\u00a0secondes", 10);
        same("Reenviar en 29 segundos", "Reenviar en 19 segundos", 10);
        same("Отправить через 29 секунд", "Отправить через 21 секунду", 8);
        same("Отправить через 29 с", "Отправить через 21 с", 8);
        same("29秒后重新发送", "19秒后重新发送", 10);
        same("29초 후 재전송", "19초 후 재전송", 10);
        same("إعادة الإرسال خلال ٢٩ ثانية", "إعادة الإرسال خلال ١٩ ثانية", 10);
        same("२९ सेकंड में फिर भेजें", "१९ सेकंड में फिर भेजें", 10);
        same("Resend in 0:29", "Resend in 0:17", 12);
        same("Resend in 1:05", "Resend in 0:55", 10);
        same("Resend in 1:00", "Resend in 59 s", 1);
        same("Open for 1:00:05", "Open for 59:55", 10);
        same("Resend in \ud835\udfd3 s", "Resend in \ud835\udfd2 s", 1);
        other("Resend in 29 s", "Resend in 17 s", 30);
        other("Resend in 29 s", "Resend in 900 s", 12);
        other("Resend in 29 s", "Resend", 29);
        other("Rent for 0:30", "Rent for 2:00", 10);
        other("Buy 60 s", "Buy 600 s", 10);

        // a clock, by as much as the wait
        same("Anna 12:31", "Anna 12:32", 5);
        same("Anna 12:31", "Anna 12:34", 185);
        same("Anna 12:59", "Anna 13:00", 40);
        same("Call 0:29", "Call 0:41", 12);
        same("Pause 0:29 / 3:12", "Pause 0:41 / 3:12", 12);
        same("الآن ١٢:٣١", "الآن ١٢:٣٢", 30);
        other("Book 12:31", "Book 18:45", 20);
        other("Book 19:00", "Book 19:30", 45);
        other("Book 19:00", "Book 18:59", 30);
        other("Anna 12:31", "Anna 12:34", 20);

        // an amount beside a time still counts
        same("Pay 50 € (29 s)", "Pay 50 € (19 s)", 10);
        other("Pay 50 € (29 s)", "Pay 900 € (19 s)", 10);
        other("Pay 50 at 12:31", "Pay 60 at 12:32", 30);

        number("Pay 50", true);
        number("٥٠", true);
        number("५०", true);
        number("½", true);
        number("Ⅳ", true);
        number("\ud835\udfd3", true);
        number("Pay", false);
        number("", false);
        number(null, false);

        System.out.println("same label: " + n + " cases, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
