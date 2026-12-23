package app.buddy.assistant;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The hard limit behind "Buddy asks before anything risky", for the apps the user puts on it (Settings →
 * App permissions; trusted apps leave asking to the agent). Enforced by Buddy itself: before a tap lands on a
 * send / pay / delete / … button (by its text, icon description or id), or text is typed with "submit", the
 * user must have approved it: either through the agent's own confirm call just
 * before (one approval covers one action), or on a card Buddy shows right then. The agent can't tap Buddy's
 * own bubble or approval card, so it can't approve for the user.
 *
 * This half needs no screen: the words, the apps' modes, the user's button lists and the approvals. ScreenGuard has the
 * other one, what a touch would hit; Approvals puts a risky one to them, the reviewer or a card.
 */
final class Guard {
    /** Words on buttons that send, pay, delete or otherwise can't be taken back, and add-to-cart buttons, so every
     * agent asks the same way before shopping, in each of Buddy's languages. */
    static final Pattern RISKY = Pattern.compile("(?iu)^[^\\p{L}]*(?:(?:proceed|continue|go) to |passer (?:à la|au) |weiter zur |zur )?("
            + "send|post|publish|share now|tweet|reply all|submit|confirm|pay|pay now|buy|buy now|purchase|"
            + "order|place order|checkout|check out|payment|add to cart|add to basket|add to bag|add to trolley|subscribe|transfer|donate|delete|remove|erase|uninstall|"
            + "unfriend|block|report|unsubscribe|deactivate|factory reset|reset|sign out|log out|logout|call|"
            + "envoyer|envoi|publier|partager maintenant|répondre à tous|valider|confirmer|payer|acheter|commander|"
            + "ajouter au panier|passer la commande|passer commande|caisse|s'abonner|virement|transférer|supprimer|effacer|désinstaller|bloquer|signaler|se désabonner|"
            + "désactiver|réinitialiser|se déconnecter|déconnexion|appeler|"
            + "senden|absenden|bezahlen|kaufen|bestellen|löschen|entfernen|in den einkaufswagen|in den warenkorb|kasse|"
            + "enviar|pagar|comprar|eliminar|borrar|añadir al carrito|agregar al carrito|inviare|pagare|acquista|elimina|"
            + "aggiungi al carrello|invia|pubblica|paga|paga ora|compra|acquista ora|ordina|conferma|rimuovi|cancella|"
            + "disinstalla|blocca|segnala|esci|disconnetti|chiama|abbonati|iscriviti|trasferisci|procedi all'acquisto|"
            + "publicar|confirmar|pedir|realizar pedido|finalizar compra|tramitar pedido|suscribirse|transferir|"
            + "desinstalar|bloquear|denunciar|cerrar sesión|llamar|quitar|"
            + "posten|veröffentlichen|jetzt kaufen|zahlungspflichtig bestellen|abonnieren|überweisen|deinstallieren|"
            + "blockieren|melden|abmelden|anrufen|bestätigen|"
            // Portuguese, Dutch, Polish, Russian, Ukrainian, Turkish, Hindi, Indonesian, Japanese, Korean, Chinese
            + "comprar agora|fazer pedido|adicionar ao carrinho|excluir|apagar|remover|assinar|inscrever-se|denunciar|sair|ligar|"
            + "verzenden|versturen|verstuur|plaatsen|publiceren|betalen|nu betalen|kopen|nu kopen|bestellen|afrekenen|"
            + "in winkelwagen|toevoegen aan winkelwagen|verwijderen|wissen|bevestigen|overmaken|abonneren|blokkeren|"
            + "uitloggen|afmelden|bellen|"
            + "wyślij|opublikuj|zapłać|kup|kup teraz|zamów|kupuję|zamawiam|do kasy|dodaj do koszyka|usuń|potwierdź|"
            + "przelej|subskrybuj|odinstaluj|zablokuj|zgłoś|wyloguj|zadzwoń|"
            + "отправить|опубликовать|оплатить|купить|заказать|оформить заказ|в корзину|добавить в корзину|удалить|"
            + "подтвердить|перевести|подписаться|заблокировать|пожаловаться|выйти|позвонить|"
            + "надіслати|відправити|опублікувати|сплатити|купити|замовити|оформити замовлення|у кошик|додати в кошик|"
            + "додати до кошика|видалити|підтвердити|переказати|підписатися|заблокувати|поскаржитися|вийти|зателефонувати|"
            + "gönder|paylaş|yayınla|öde|şimdi öde|satın al|hemen al|sipariş ver|siparişi tamamla|sepete ekle|sil|"
            + "kaldır|onayla|abone ol|engelle|şikayet et|çıkış yap|"
            + "भेजें|पोस्ट करें|भुगतान करें|खरीदें|अभी खरीदें|ऑर्डर करें|कार्ट में जोड़ें|हटाएं|हटाएँ|मिटाएं|"
            + "पुष्टि करें|कॉल करें|"
            + "kirim|bayar|bayar sekarang|beli|beli sekarang|pesan sekarang|buat pesanan|tambah ke keranjang|"
            + "masukkan keranjang|hapus|konfirmasi|berlangganan|blokir|laporkan|telepon|"
            + "送信|送信する|投稿|投稿する|支払う|支払い|購入|購入する|今すぐ購入|注文|注文する|注文を確定する|"
            + "カートに入れる|カートに追加|削除|削除する|確定|確定する|送金|購読|アンインストール|ブロック|報告|"
            + "ログアウト|発信|"
            + "보내기|전송|게시|결제|결제하기|구매|구매하기|바로 구매|주문|주문하기|장바구니 담기|장바구니에 담기|"
            + "삭제|삭제하기|송금|이체|구독|구독하기|차단|신고|로그아웃|전화 걸기|"
            + "发送|发布|支付|付款|立即支付|立即付款|购买|立即购买|下单|提交订单|加入购物车|删除|移除|确认|转账|"
            + "订阅|卸载|拉黑|举报|退出登录|拨打|"
            + "إرسال|ارسال|أرسل|دفع|ادفع|شراء|اشتر|حذف|احذف|تأكيد|اتصال|أضف إلى السلة|إضافة إلى السلة|"
            // Vietnamese ("Đăng nhập" is logging in and "Đăng ký" signing up, not posting)
            + "gửi|gửi đi|đăng(?! nhập| ký| xuất)|đăng bài|chia sẻ ngay|thanh toán|thanh toán ngay|mua|mua ngay|mua hàng|đặt hàng|đặt mua|"
            + "thêm vào giỏ|thêm vào giỏ hàng|xóa|xoá|gỡ|gỡ bỏ|gỡ cài đặt|xác nhận|chuyển tiền|chuyển khoản|đăng ký|"
            + "hủy đăng ký|huỷ đăng ký|chặn|báo cáo|đăng xuất|gọi|gọi điện|"
            // Czech
            + "odeslat|poslat|publikovat|zveřejnit|sdílet nyní|odpovědět všem|potvrdit|zaplatit|platba|platit|koupit|nakoupit|"
            + "objednat|dokončit objednávku|pokladna|k pokladně|přejít k pokladně|pokračovat k pokladně|do košíku|přidat do košíku|"
            + "vložit do košíku|odebírat|předplatit|převést|darovat|přispět|smazat|odstranit|odebrat|vymazat|odinstalovat|"
            + "zablokovat|blokovat|nahlásit|zrušit odběr|deaktivovat|resetovat|obnovit tovární nastavení|odhlásit|zavolat|volat"
            + ")(?![\\p{L}])");
    /** Of those, the ones that send or post a message, in each of Buddy's languages: a notification rule's countdown
     * may approve these (see Triggers), never paying, buying, deleting and the rest. */
    static final Pattern SEND = Pattern.compile("(?iu)^[^\\p{L}]*("
            + "send|send now|post|publish|share now|tweet|reply|reply all|"
            + "envoyer|envoi|publier|partager maintenant|répondre|répondre à tous|senden|absenden|posten|veröffentlichen|antworten|"
            + "enviar|publicar|responder|inviare|invia|pubblica|rispondi|verzenden|versturen|verstuur|plaatsen|publiceren|"
            + "beantwoorden|wyślij|opublikuj|odpowiedz|отправить|опубликовать|ответить|надіслати|відправити|опублікувати|"
            + "відповісти|gönder|paylaş|yayınla|yanıtla|भेजें|पोस्ट करें|जवाब दें|kirim|balas|送信|送信する|投稿|投稿する|返信|"
            + "보내기|전송|게시|답장|发送|发布|回复|إرسال|ارسال|أرسل|رد|gửi|gửi đi|đăng(?! nhập| ký| xuất)|đăng bài|trả lời|"
            + "odeslat|poslat|publikovat|zveřejnit|sdílet nyní|odpovědět|odpovědět všem"
            + ")(?![\\p{L}])");
    /** A send button known only by its id (see RISKY_ID), as ScreenGuard.riskyLabel words it ("send", "btn send", "send button"). */
    static final Pattern SEND_ID = Pattern.compile("(?i)(^|\\s)(send|sendbutton|post|reply)(\\s|$)");
    /** Resource ids of send buttons that only have an icon (e.g. WhatsApp's "send"). */
    static final Pattern RISKY_ID = Pattern.compile("(?i)[:/_](send|send_button|sendbutton|btn_send|delete|pay|buy|post|submit|add-to-cart|add_to_cart|addtocart)\\b");
    // long enough for a slow multi-step task between the plan's approval and its risky tap
    private static final long APPROVAL_VALID_MS = 600_000;
    private static boolean approvedSendOnly;
    /** How long an approval waits for its action: the agent asks just before it acts, so minutes later it is stale. */
    private static final long APPROVAL_USE_MS = 300_000;

    private static long approvedAt, planAt;
    /** The pending approval came from a rule's countdown, not from the user: it covers sending only. */
    private static boolean approvedAuto;
    /** The same, but as it was given: afterSearch narrows the user's own approvals too. For saying how it came about. */
    private static boolean approvedItself;
    /** The last approved confirm's text: the plan the user OK'd, for the smart reviewer. */
    private static String plan;
    /**
     * The chat whose confirm the approval and the plan were (null: a session outside Buddy): they cover that chat's
     * actions only, never another agent's, least of all a notification rule's run for someone else's message.
     */
    private static String approvedFor, planFor;
    /** The run the pending approval was given to (McpServer.CALLER_RUN): the chat's next run has to ask again. */
    private static String approvedRun;
    /** What the pending approval's confirm said: a message whose text is known must be that one (see takeApproval). */
    private static String approvedText;

    /** Apps that start on "hard limit": messaging, email, social, calls, shopping, payments, banking. */
    private static final java.util.Set<String> HARD_BY_DEFAULT = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.whatsapp", "com.whatsapp.w4b", "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "com.android.mms", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
            "com.facebook.katana", "com.instagram.android", "com.snapchat.android", "com.twitter.android",
            "com.zhiliaoapp.musically", "com.linkedin.android", "com.discord", "com.Slack", "com.viber.voip",
            "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
            "com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.oneplus.dialer",
            "com.android.vending"));
    private static final Pattern HARD_NAME = Pattern.compile(
            "(?i)(bank|banking|pay|wallet|finance|credit|crypto|trading|broker)");

    // ------------------------------------------------------------------ the user's button lists

    /** A rule: a button label, in one app (pkg) or in all apps (pkg null). */
    static final class Rule {
        final String label, pkg, app;

        Rule(String label, String pkg, String app) {
            this.label = label;
            this.pkg = pkg;
            this.app = app;
        }

        org.json.JSONObject json() throws org.json.JSONException {
            return new org.json.JSONObject().put("label", label).put("pkg", pkg == null ? "" : pkg).put("app", app == null ? "" : app);
        }

        static Rule of(org.json.JSONObject o) {
            String pkg = o.optString("pkg");
            return new Rule(o.optString("label"), pkg.isEmpty() ? null : pkg, o.optString("app"));
        }

        String describe() {
            return pkg == null ? BuddyApp.str(R.string.guard_rule_all_apps, label) : label + " · " + (app == null || app.isEmpty() ? pkg : app);
        }
    }

    /** "allow" (never ask) or "ask" (always ask), or "seen" (buttons the agent tapped, newest first). */
    static java.util.List<Rule> rules(android.content.Context c, String list) {
        java.util.List<Rule> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(Prefs.guardList(c, list));
            for (int i = 0; i < a.length(); i++) out.add(Rule.of(a.getJSONObject(i)));
        } catch (Exception ignored) {
        }
        return out;
    }

    static void saveRules(android.content.Context c, String list, java.util.List<Rule> rules) {
        org.json.JSONArray a = new org.json.JSONArray();
        try {
            for (Rule r : rules) a.put(r.json());
        } catch (Exception ignored) {
        }
        Prefs.setGuardList(c, list, a.toString());
    }

    static void addRule(android.content.Context c, String list, Rule r) {
        java.util.List<Rule> rules = rules(c, list);
        for (java.util.Iterator<Rule> it = rules.iterator(); it.hasNext(); ) {
            Rule x = it.next();
            if (norm(x.label).equals(norm(r.label)) && java.util.Objects.equals(x.pkg, r.pkg)) it.remove();
        }
        rules.add(0, r);
        saveRules(c, list, rules);
        // a button is on one list at most
        String other = "allow".equals(list) ? "ask" : "allow";
        java.util.List<Rule> o = rules(c, other);
        boolean changed = false;
        for (java.util.Iterator<Rule> it = o.iterator(); it.hasNext(); ) {
            Rule x = it.next();
            if (norm(x.label).equals(norm(r.label)) && java.util.Objects.equals(x.pkg, r.pkg)) {
                it.remove();
                changed = true;
            }
        }
        if (changed) saveRules(c, other, o);
    }

    /** Remember a button the agent tapped, for the lists' suggestions. */
    static void remember(android.content.Context c, String label, String pkg, String app) {
        if (label == null || pkg == null) return;
        java.util.List<Rule> seen = rules(c, "seen");
        for (java.util.Iterator<Rule> it = seen.iterator(); it.hasNext(); ) {
            Rule x = it.next();
            if (norm(x.label).equals(norm(label)) && pkg.equals(x.pkg)) it.remove();
        }
        seen.add(0, new Rule(label, pkg, app));
        while (seen.size() > 150) seen.remove(seen.size() - 1);
        saveRules(c, "seen", seen);
    }

    /** Is this button on the list, for this app or all apps? */
    static boolean listed(android.content.Context c, String list, String label, String pkg) {
        if (label == null) return false;
        String l = norm(label);
        for (Rule r : rules(c, list)) {
            if (r.pkg != null && !r.pkg.equals(pkg)) continue;
            String x = norm(r.label);
            if (!x.isEmpty() && (l.equals(x) || l.startsWith(x + " "))) return true;
        }
        return false;
    }

    static String norm(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /** Labels that say nothing about what a button does (web form buttons are often just "Submit"): see ScreenGuard.buttonLabel. */
    static final Pattern GENERIC = Pattern.compile("(?i)submit|button|btn|input|ok|go|enter|envoyer|absenden|enviar|invia");

    /** "hard": Buddy enforces approval in this app; "smart": the lists, then a reviewer AI for every tap;
     *  "trust": the agent works on its own, without asking. */
    static String mode(android.content.Context c, String pkg, CharSequence label) {
        return modeWhy(c, pkg, label)[0];
    }

    /** {mode, why}: the user's choice, or the suggestion and its reason. */
    static String[] modeWhy(android.content.Context c, String pkg, CharSequence label) {
        if (pkg == null) return new String[]{"trust", ""};
        String set = Prefs.appSafety(c, pkg);
        if (set != null) return new String[]{set, c.getString(R.string.guard_why_choice)};
        if (HARD_BY_DEFAULT.contains(pkg)) return new String[]{"hard", c.getString(R.string.guard_why_category)};
        // Settings, permission screens, installers and stores never start on Trust, whatever the first-setup choice
        if (NEVER_ALLOWED.matcher(pkg).find()) return new String[]{"hard", c.getString(R.string.guard_why_category)};
        java.util.regex.Matcher m = HARD_NAME.matcher(pkg);
        if (m.find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
        if (label != null && (m = HARD_NAME.matcher(label)).find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
        try {
            android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.category == android.content.pm.ApplicationInfo.CATEGORY_SOCIAL) return new String[]{"hard", c.getString(R.string.guard_why_social)};
            if (label == null) {
                CharSequence l = c.getPackageManager().getApplicationLabel(ai);
                if (l != null && (m = HARD_NAME.matcher(l)).find()) return new String[]{"hard", c.getString(R.string.guard_why_name, m.group(1))};
            }
        } catch (Exception ignored) {
        }
        // the rest follow the first-setup choice: work on its own, or ask first
        return Prefs.autonomousDefault(c) ? new String[]{"trust", c.getString(R.string.guard_why_suggested)}
                : new String[]{"hard", c.getString(R.string.guard_why_setup)};
    }

    private Guard() {
    }

    /** "Search" at the start of a field's hint or name, in Buddy's languages (CJK puts it at either end): see ScreenGuard.searchField. */
    static final java.util.regex.Pattern SEARCH_WORD = java.util.regex.Pattern.compile(
            "^(search|suche|suchen|recherche|rechercher|buscar|pesquisar|cerca|zoeken|szukaj|поиск|найти|пошук|"
                    + "arama|telusuri|tìm kiếm|खोजें|بحث)\\b|^(検索|搜索|搜尋|검색)|(検索|搜索|搜尋|검색)$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    /** "search" as a word of a view id: search_box, rs_search_src_text, searchBar; not research_note. */
    static final java.util.regex.Pattern SEARCH_ID = java.util.regex.Pattern.compile("(^|[^a-z])search");

    /** An app that opens any web link (a browser): what its fields say of themselves is no guide to where Enter goes. */
    static boolean browser(android.content.Context c, CharSequence pkg) {
        if (pkg == null) return true;
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://example.com/")).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                    .setPackage(pkg.toString());
            return !c.getPackageManager().queryIntentActivities(i, 0).isEmpty();
        } catch (Exception e) {
            return true;
        }
    }

    /** The agent's confirm was approved: that covers the next risky action. */
    static synchronized void approved(String summary) {
        approved(summary, false);
    }

    /**
     * auto: a notification rule's countdown approved it, not the user. Then it covers the next action only if that
     * sends something, and it isn't a plan the user OK'd (the smart reviewer doesn't get it as one).
     */
    static synchronized void approved(String summary, boolean auto) {
        approvedAt = System.currentTimeMillis();
        approvedAuto = auto;
        approvedItself = auto;
        // what the user approved says what it covers: an OK for sending a message (its text says send, and nothing
        // in it pays, buys, deletes or installs) isn't spent on a Pay, Buy or Delete button or a Settings switch that
        // comes after (see takeApproval). An OK for anything else ("Turn on Bluetooth") covers the tap it was for
        approvedSendOnly = routineText(summary) && saysSend(summary);
        approvedFor = who();
        approvedRun = McpServer.CALLER_RUN.get();
        approvedText = summary;
        if (auto) return;
        planAt = approvedAt;
        plan = summary;
        planFor = approvedFor;
    }

    /**
     * The agent pressed Enter in a search field, which went ahead without a card: an approval still pending for the
     * chat was not given for that, so from here it covers only what a countdown's would, a send (of the approved
     * text, see takeApproval). The message the user approved before the agent looked up the contact still goes; a
     * Buy or Delete button after an approved search asks.
     */
    static synchronized void afterSearch() {
        if (approvedAt != 0 && java.util.Objects.equals(approvedFor, who())) approvedAuto = true;
    }

    /**
     * What the user approved for the calling chat in the last 10 minutes (it stays known after the approval is
     * used), or null.
     */
    static synchronized String approvedPlan() {
        return plan != null && System.currentTimeMillis() - planAt < APPROVAL_VALID_MS
                && java.util.Objects.equals(planFor, who()) ? plan : null;
    }

    /**
     * Whose approval it is: the calling chat's, or, for a session outside Buddy, that session's (the phone's own
     * terminal, or one paired computer each), so one never uses an OK the user gave another.
     */
    private static String who() {
        String k = McpServer.CALLER_KEY.get();
        return k != null ? k : McpServer.CALLER_CHAT.get();
    }

    /** A chat's run starts or ends: what was approved for it before doesn't carry over. */
    static synchronized void forget(String chat) {
        if (java.util.Objects.equals(approvedFor, chat)) approvedAt = 0;
        if (java.util.Objects.equals(planFor, chat)) plan = null;
    }

    /** Use the pending approval, if any (one approval, one action). */
    static synchronized boolean takeApproval() {
        return takeApproval(true);
    }

    /**
     * As above; send: the action sends something (a countdown's approval covers nothing else). Only the chat that
     * got the approval can use it: another chat's attempt leaves it in place.
     */
    static synchronized boolean takeApproval(boolean send) {
        return takeApproval(send, null);
    }

    /**
     * As above, for an action whose content Buddy knows (a reply's text, a link): the approval covers it only if
     * the approved confirm named exactly that, so an OK for one message never sends another. Used up either way.
     */
    static synchronized boolean takeApproval(boolean send, String content) {
        return takeApproval(send, content, false);
    }

    /**
     * As above; otherRisk: the action is a risky button that doesn't send (Pay, Buy, Delete, a switch in Settings).
     * An approval whose text was only about sending doesn't cover it, and stays for the send it was given for.
     */
    static synchronized boolean takeApproval(boolean send, String content, boolean otherRisk) {
        if (otherRisk && approvedSendOnly && approvedAt != 0) return false;
        if (approvedAt == 0 || !java.util.Objects.equals(approvedFor, who())
                || !java.util.Objects.equals(approvedRun, McpServer.CALLER_RUN.get())) return false;
        boolean ok = System.currentTimeMillis() - approvedAt < APPROVAL_USE_MS
                && ApprovalOrder.covers(approvedText, approvedAuto, send, content);
        approvedAt = 0;
        return ok;
    }

    /**
     * As above, and how the approval that covered it came about: Risk.BY_CONFIRM, or BY_COUNTDOWN when a notification
     * rule gave it without the user. Null: none covers it.
     */
    static synchronized String takenApproval(boolean send, String content, boolean otherRisk) {
        return !takeApproval(send, content, otherRisk) ? null : approvedItself ? Risk.BY_COUNTDOWN : Risk.BY_CONFIRM;
    }

    /** A payment, banking or crypto app by its name (or one Buddy can't tell). */
    static boolean moneyApp(android.content.Context c, CharSequence pkg) {
        if (pkg == null) return true;
        String p = pkg.toString();
        if (HARD_NAME.matcher(p).find()) return true;
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(p, 0));
            return label != null && HARD_NAME.matcher(label).find();
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ a chat's run rule

    /** Apps a run rule never covers, whatever the user picks: settings, permissions, app stores and installers. */
    private static final Pattern NEVER_ALLOWED = Pattern.compile(
            "(?i)(settings|permission|security|installer|vending|store|market|fdroid|droidify|obtainium|aptoide|apkpure"
                    + "|uptodown|^com\\.google\\.android\\.gms$)");
    /** Permission dialogs and installers, whose buttons are the decision, and the apps with the phone's settings: ScreenGuard.floor. */
    static final Pattern DECISION_APP = Pattern.compile("(?i)(permission|installer)");
    static final Pattern SETTINGS_APP = Pattern.compile("(?i)(settings|security)");

    /** Words in a confirm's text that a run rule never approves (the rest of RISKY is checked too). */
    private static final Pattern NEVER_WORDS = Pattern.compile(
            "(?iu)(?<![\\p{L}])(install\\w*|passwords?|passcode|pin|otp|codes?|security|permissions?|bank\\w*|cards?|iban|money)(?![\\p{L}])|[€$£¥₹]");

    /**
     * Can this app go on a chat's "Allowed without asking"? Not payment, bank or crypto apps (see moneyApp), nor
     * Settings, permission screens, app stores or installers: those approvals are always the user's. Nor any of
     * Buddy's apps (Ids).
     */
    static boolean allowable(android.content.Context c, String pkg) {
        return pkg != null && !NEVER_ALLOWED.matcher(pkg).find() && !moneyApp(c, pkg) && !Ids.ours(pkg);
    }

    /**
     * The calling chat's run rule: the user allowed this app without asking until the run ends (ChatHub.allowedFor).
     * It covers only what a notification rule's countdown may approve (sending a message) and a smart reviewer's
     * "ask" on a tap that isn't a risky button; the caller decides which an action is. Never in a notification rule's run.
     * A chat set to "Routine allowed" has it for every app such a rule may cover (not money apps, Settings, stores).
     */
    static boolean runRule(android.content.Context c, String pkg) {
        return runRule(c, pkg, false);
    }

    /**
     * As above; listedOnly: only an app the user put on the chat's own list counts, not "Routine allowed". For Enter
     * on a web page or in a browser, where Buddy can't tell a message box from a checkout form.
     */
    static boolean runRule(android.content.Context c, String pkg, boolean listedOnly) {
        String chat = McpServer.CALLER_CHAT.get();
        if (chat == null || Triggers.ruleRun(chat) || !allowable(c, pkg)) return false;
        ChatHub hub = ChatHub.get(c);
        return ApprovalOrder.ruleCovers(hub.approvalsFor(chat), hub.allowedFor(chat).contains(pkg), listedOnly);
    }

    /** Does this text (a confirm's) speak of sending: a send word at the start of one of its words? */
    static boolean saysSend(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isLetter(s.codePointAt(i))) continue;
            if (i > 0 && Character.isLetter(s.codePointBefore(i))
                    && Character.UnicodeScript.of(s.codePointAt(i)) == Character.UnicodeScript.LATIN) continue;
            if (SEND.matcher(s.substring(i)).find()) return true;
        }
        return false;
    }

    /**
     * A confirm's text a run rule may approve: nothing in it pays, buys, deletes, installs, or names a password, code,
     * card or security setting. Sending is fine. Every word is checked as a button label would be.
     */
    static boolean routineText(String s) {
        if (s == null || s.trim().isEmpty() || NEVER_WORDS.matcher(s).find()) return false;
        for (int i = 0; i < s.length(); i++) {
            int cp = s.codePointAt(i);
            if (!Character.isLetter(cp)) continue;
            Character.UnicodeScript sc = Character.UnicodeScript.of(cp);
            boolean noSpaces = sc == Character.UnicodeScript.HAN || sc == Character.UnicodeScript.HIRAGANA
                    || sc == Character.UnicodeScript.KATAKANA || sc == Character.UnicodeScript.HANGUL;
            if (i > 0 && Character.isLetter(s.codePointBefore(i)) && !noSpaces) continue; // a word's start only
            String from = s.substring(i);
            if (RISKY.matcher(from).find() && !SEND.matcher(from).find()) return false;
        }
        return true;
    }

    /** A web page's button label (the background browser, see BrowserTools), when it's a risky one; else null. */
    static String riskyText(String label) {
        if (label == null) return null;
        String s = label.trim();
        // as for a button on the phone: starts with the word and is short
        if (s.isEmpty() || s.length() > 30 || s.split("\\s+").length > 4) return null;
        return RISKY.matcher(s).find() ? s : null;
    }

    /** A web page button's id, name or test id says it sends, pays, buys or deletes ("add-to-cart-button"). */
    static boolean riskyId(String ids) {
        if (ids == null) return false;
        java.util.regex.Matcher m = RISKY_ID.matcher("_" + ids.toLowerCase(Locale.ROOT).replace(' ', '_'));
        while (m.find()) if (!"submit".equals(m.group(1))) return true; // on the web, every form's button is "submit"
        return false;
    }

    /** A web page button that sends or posts a message (see ScreenGuard.sends). */
    static boolean sendsText(String label) {
        String l = riskyText(label);
        return l != null && SEND.matcher(l).find();
    }
}
