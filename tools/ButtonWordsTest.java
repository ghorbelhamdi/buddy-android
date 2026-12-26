package app.buddy.assistant;

/** The words Guard asks on, as tools/button-words-test.sh runs it. */
public final class ButtonWordsTest {
    private static int failed, checks;

    /** Buttons that pay, buy or delete: they ask, and neither a countdown nor an OK for sending covers them. */
    private static final String[] OTHER = {
            "Yes, delete", "YES, DELETE", "Yes delete", "Yes, delete it", "Yes – remove", "OK, delete", "Okay, buy now", "Sure, pay",
            "Yes, place your order", "Yes, continue to checkout",
            "Place your order", "Place order", "Place my order", "Complete purchase", "Complete your purchase", "Complete order",
            "Finish payment", "Finalize order", "Finalise order", "Submit order", "Send order", "Yes, send order", "Buy now", "Delete",
            "Delete history", "Delete chat", "Order", "Order now", "Proceed to checkout", "🗑 Yes, delete",
            "Oui, supprimer", "D’accord, payer", "Passer votre commande", "Finaliser la commande", "Finaliser l’achat", "Terminer l'achat",
            "Envoyer la commande", "Procéder au paiement",
            "Ja, löschen", "Ja, jetzt kaufen", "Bestellung abschließen", "Bestellung absenden", "Kauf abschließen", "Jetzt bestellen",
            "Jetzt zahlungspflichtig bestellen", "Jetzt kostenpflichtig bestellen",
            "Sí, eliminar", "Si, borrar", "Realizar el pedido", "Finalizar la compra", "Completar pago", "Enviar pedido",
            "Sì, elimina", "Completa l'ordine", "Completa acquisto", "Invia ordine", "Effettua il pagamento",
            "Sim, excluir", "Concluir compra", "Finalizar pedido", "Fazer o pedido",
            "Ja, verwijderen", "Bestelling plaatsen", "Je bestelling plaatsen", "Aankoop voltooien", "Nu bestellen",
            "Tak, usuń", "Złóż zamówienie", "Dokończ zakup", "Wyślij zamówienie",
            "Да, удалить", "Завершить покупку", "Подтвердить заказ", "Отправить заказ",
            "Так, видалити", "Завершити покупку", "Надіслати замовлення",
            "Evet, sil", "Tamam, satın al", "Siparişi ver", "Siparişinizi tamamla", "Alışverişi tamamla", "Ödeme yap",
            "हाँ, हटाएं", "हां, मिटाएं", "जी हाँ, हटाएँ", "ऑर्डर दें", "अपना ऑर्डर दें", "खरीदारी पूरी करें",
            "Ya, hapus", "Oke, bayar", "Selesaikan pesanan", "Selesaikan pembayaran", "Kirim pesanan",
            "はい、削除", "はい、削除する", "はい、削除します", "注文を確定", "ご注文を確定する", "購入を完了する", "今すぐ注文する",
            "네, 삭제", "예, 삭제하기", "지금 결제하기", "바로 주문", "구매 확정",
            "是，删除", "是的，删除", "好的，付款", "确认删除", "确定删除", "确认支付", "确认订单", "完成支付", "立即下单",
            "نعم، حذف", "موافق، دفع", "إتمام الطلب", "إتمام عملية الشراء", "تأكيد الطلب", "إرسال الطلب",
            "Có, xóa", "Đồng ý, thanh toán", "Hoàn tất đơn hàng", "Gửi đơn hàng",
            "Ano, smazat", "Dokončit nákup", "Odeslat objednávku", "Potvrdit platbu"};

    /** Buttons that only send: they ask too, and a rule's countdown may approve them. */
    private static final String[] SENDS = {"Send", "Send message", "Yes, send", "OK, send", "Yes, post", "Oui, envoyer", "Ja, senden",
            "Sí, enviar", "Sì, invia", "Sim, enviar", "Ja, verzenden", "Tak, wyślij", "Да, отправить", "Так, надіслати",
            "Evet, gönder", "हाँ, भेजें", "Ya, kirim", "はい、送信する", "はい、送信します", "네, 보내기", "是的，发送", "确认发送", "نعم، إرسال",
            "Có, gửi", "Ano, odeslat"};

    /** Everyday buttons and links: no card. */
    private static final String[] FREE = {"Yes", "OK", "Okay", "Yes, continue", "Yes, please", "OK, got it", "Yes, I agree", "No, keep it",
            "Order history", "Order history ›", "Your orders", "Orders", "My orders", "Track your order", "How to place an order",
            "Complete profile", "Complete your profile", "Complete setup", "Complete", "Finish", "Finish setup", "Place", "Places",
            "Placeholder", "Sent", "Deleted", "Don't delete", "Search", "Yes, search", "Search orders", "Purchases", "Completed purchases",
            "Next", "Continue", "Save", "Settings", "Okra, buy", "Yesterday, delete", "How to delete", "Sarah: yes, delete it", "Yes, send it to me when you can",
            "Oui", "Oui, continuer", "Vos commandes", "Compléter le profil", "Rechercher", "Ja", "Ja, weiter", "Meine Bestellungen",
            "Bestellung verfolgen", "Jetzt suchen", "Sí", "Sí, continuar", "Mis pedidos", "Completar perfil", "Buscar", "Sì", "Sì, continua",
            "I miei ordini", "Completa profilo", "Sim", "Meus pedidos", "Concluir", "Bestellingen", "Bestelling volgen", "Tak",
            "Moje zamówienia", "Dokończ profil", "Да", "Да, продолжить", "Мои заказы", "Завершить", "Так", "Мої замовлення",
            "Evet", "Evet, devam et", "Siparişlerim", "Ara", "हाँ", "मेरे ऑर्डर", "Ya", "Ya, lanjutkan", "Pesanan saya", "はい", "はい、続ける",
            "注文履歴", "検索", "네", "네, 계속", "내 주문", "是", "是的，继续", "确定", "我的订单", "是否删除", "订单历史", "搜索",
            "نعم", "نعم، متابعة", "طلباتي", "بحث", "Có", "Có, tiếp tục", "Đơn hàng của tôi", "Hoàn tất", "Ano", "Ano, pokračovat",
            "Moje objednávky", "Dokončit", "Hledat"};

    private static void check(String what, boolean ok) {
        checks++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    /** A web page's button or Enter: does it ask, and is an OK for a message enough for it? */
    private static void press(String what, WebRisk r, boolean asks, boolean sendCovers) {
        check((asks ? "must ask: " : "must not ask: ") + what, r.risky == asks);
        if (!asks) return;
        Guard.approved("Send “On my way” to Anna");
        check("an OK for a message on " + what, take(r) == sendCovers);
        Guard.approved("Pay 20 € to the shop and delete the account “" + r.name + "” and send it");
        check("an OK for just that on " + what, take(r));
    }

    /** As BrowserTools asks. */
    private static boolean take(WebRisk r) {
        return Guard.takeApproval(!r.other && Guard.sendsText(r.name, true), "", r.other, r.says, false, null, r.money);
    }

    /** Is its card the phone's only, whatever its words? */
    private static void money(String what, WebRisk r, boolean yes) {
        check((yes ? "pays: " : "doesn't pay: ") + what, r.money == yes);
    }

    private static WebRisk click(String label, String title, String ids, boolean payForm, String where) {
        return WebRisk.click(label, title, ids, "button", true, payForm, where);
    }

    private static WebRisk enter(String label, String title, String ids, boolean payForm, String url, boolean search) {
        return WebRisk.enter(label, title, ids, payForm, "/go main", url, search);
    }

    private static void web() {
        final String page = "https://example.com/page", shop = "https://example.com/checkout/2";
        press("a bin titled Delete comment", click("🗑", "Delete comment", "", false, page), true, false);
        press("OK titled Buy now", click("OK", "Buy now", "", false, page), true, false);
        press("an icon with the id delete", click("", "", "delete", false, page), true, false);
        press("an icon with the id delete and a class", click("", "", "delete btn btn-icon", false, page), true, false);
        press("Submit with the id delete and a class", click("Submit", "", "delete btn", false, page), true, false);
        press("an icon with the id send and a class", click("", "", "send btn", false, page), true, true);
        press("Next with classes that say nothing", click("Next", "", "submit btn btn-primary postal", false, page), false, false);
        // delete, pay and buy anywhere in a name, as a whole part of it
        for (String id : new String[]{"btn-buy", "checkout-pay-button", "deleteItem", "btnDelete", "js_btn_pay", "buyNow", "BUY-NOW",
                "product-form__buy", "cart.pay", "form:btn-pay", "XPayButton", "btn btn-primary btn-buy", "apple-pay-button", "pay"}) {
            press("an icon with the id " + id, click("", "", id, false, page), true, false);
            press("Continue with the id " + id, click("Continue", "", id, false, page), true, false);
        }
        // (a name that starts with post or send asks as it did, and an OK for a message covers it)
        for (String id : new String[]{"post-title", "payload", "buyer-info", "display", "btn-submit", "blog-post-link", "send-to-top",
                "replyCount", "undelete", "deleted-items", "paypal-logo", "repay-info", "Buyout", "xprépay", "play-button"}) {
            press("an icon with the id " + id, click("", "", id, false, page), id.startsWith("post-") || id.startsWith("send-"), true);
        }
        press("Learn more with the id btn-buy", click("Learn more", "", "btn-buy", false, page), false, false);
        press("OK with the id pay", click("OK", "", "pay", false, page), true, false);
        for (String l : new String[]{"Continue", "Submit", "Next", ""}) {
            press("“" + l + "” of a form with card fields", click(l, "", "", true, page), true, false);
            press("“" + l + "” on a checkout page", click(l, "", "", false, shop), true, false);
        }
        press("Envoyer on a checkout page", click("Envoyer", "", "", false, shop), true, false);
        press("Send of a form with card fields", click("Send", "", "", true, page), true, false);
        press("Submit on an ordinary form", click("Submit", "Submit", "submit", false, page), true, true);
        press("Continue with the id send", click("Continue", "", "send", false, page), true, true);
        press("an arrow titled Send", click("➤", "Send", "", false, page), true, true);
        press("Send", click("Send", "", "", false, page), true, true);
        press("Continue on an ordinary form", click("Continue", "", "submit", false, page), false, false);

        // answered on the phone only: a payment, also when the button's words don't say so
        for (String l : new String[]{"Continue", "Submit", "Send", ""}) {
            money("“" + l + "” of a form with card fields", click(l, "", "", true, page), true);
            money("Enter, “" + l + "” of a form with card fields", enter(l, "", "", true, page, false), true);
            money("“" + l + "” with the id btn-buy", click(l, "", "btn-buy", false, page), !l.equals("Send"));
            money("“" + l + "” on an ordinary form", click(l, "", "submit", false, page), false);
            money("Enter, “" + l + "” on an ordinary form", enter(l, "", "submit", false, page, false), false);
        }
        money("Continue on a checkout page", click("Continue", "", "", false, shop), true);
        money("Enter, Continue on a checkout page", enter("Continue", "", "", false, shop, false), true);
        money("Enter, an address search in the payment form", enter("Continue", "", "", true, page, true), true);
        money("Enter, a search box on a checkout page", enter("Go", "", "btn-buy", false, shop, true), false);
        money("OK with the id delete", click("OK", "", "delete", false, page), false);

        press("Enter, Continue of a form with card fields", enter("Continue", "", "", true, page, false), true, false);
        press("Enter, Continue on a checkout page", enter("Continue", "", "", false, shop, false), true, false);
        press("Enter, a button titled Delete account", enter("OK", "Delete account", "", false, page, false), true, false);
        press("Enter, a button with the id buy", enter("Go", "", "buy", false, page, false), true, false);
        press("Enter, Pay now", enter("Pay now", "", "", false, page, false), true, false);
        press("Enter, Submit", enter("Submit", "", "", false, page, false), true, true);
        press("Enter, an arrow titled Submit", enter("➤", "Submit", "", false, page, false), true, true);
        press("Enter, an address search in the payment form", enter("Continue", "", "", true, page, true), true, false);
        press("Enter, a login form", enter("Log in", "submit", "submit btn-submit", false, page, false), false, false);
        press("Enter, a login form's first step", enter("Next", "", "submit", false, page, false), false, false);
        press("Enter, a login form on a checkout page", enter("Log in", "", "", false, shop, false), false, false);
        press("Enter, a search box", enter("Go", "Submit", "submit", false, page, true), false, false);
        press("Enter, a search box on a checkout page", enter("Go", "", "", false, shop, true), false, false);
        press("Enter, a search box without a button", enter("", "", "", false, shop, true), false, false);
    }

    /** A label, and whether it asks as a real button (also a long one), as any other text, and as a link on a web page: y or n each. */
    private static final String[][] LABELS = {
            // a whole sentence on a button
            {"Pay €50 to Anna Smith", "ynn"}, {"Pay $1,250.00 to John Smith", "ynn"}, {"Delete this message for everyone", "ynn"},
            {"Subscribe for $9.99 per month", "ynn"}, {"Buy now with 1-Click for €49.99", "ynn"}, {"Order and pay now with PayPal", "ynn"},
            {"Slide to pay", "yyy"}, {"Swipe to confirm", "yyy"}, {"Nachricht für alle Teilnehmer endgültig löschen", "ynn"},
            // the word at the end
            {"Nachricht senden", "yyy"}, {"Für alle löschen", "yyy"}, {"Chat löschen", "yyy"}, {"Konto löschen", "yyy"}, {"Geld senden", "yyy"},
            {"Bericht verzenden", "yyy"}, {"Voor iedereen verwijderen", "yyy"}, {"Mesaj gönder", "yyy"}, {"Herkesten sil", "yyy"},
            {"Para gönder", "yyy"}, {"メッセージを送信", "yyy"}, {"全員から削除", "yyy"}, {"チャットを削除する", "yyy"}, {"메시지 보내기", "yyy"},
            {"모두에게서 삭제", "yyy"}, {"संदेश भेजें", "yyy"}, {"सभी के लिए हटाएं", "yyy"}, {"सन्देश पठाउनुहोस्", "yyy"}, {"खाता मेटाउनुहोस्", "yyy"},
            {"भुक्तानी गर्नुहोस्", "yyy"}, {"Tout supprimer", "yyy"},
            // Chinese: the verb and what it is done to
            {"发送消息", "yyy"}, {"删除聊天", "yyy"}, {"删除消息", "yyy"}, {"确认支付50元", "yyy"}, {"全部删除", "yyy"}, {"清空聊天记录", "yyy"},
            // what lets something in; a link only leads there
            {"Install", "yyn"}, {"Install anyway", "yyn"}, {"Allow", "yyn"}, {"Always allow", "yyn"}, {"Approve", "yyn"}, {"Authorize", "yyn"},
            {"Authorize My Great Application to use your account", "ynn"}, {"Book now", "yyn"}, {"Place bid", "yyn"}, {"Accept request", "yyn"},
            {"Accept and pay", "yyn"}, {"Installer", "yyn"}, {"Autoriser", "yyn"}, {"Installieren", "yyn"}, {"App installieren", "yyn"},
            {"Zulassen", "yyn"}, {"Genehmigen", "yyn"}, {"Jetzt buchen", "yyn"}, {"Permitir", "yyn"}, {"Instalar", "yyn"}, {"Reservar", "yyn"},
            {"Consenti", "yyn"}, {"Installa", "yyn"}, {"Aprovar", "yyn"}, {"Toestaan", "yyn"}, {"Installeren", "yyn"}, {"Zezwól", "yyn"},
            {"Zainstaluj", "yyn"}, {"Разрешить", "yyn"}, {"Установить", "yyn"}, {"Дозволити", "yyn"}, {"Встановити", "yyn"}, {"İzin ver", "yyn"},
            {"Yükle", "yyn"}, {"अनुमति दें", "yyn"}, {"इंस्टॉल करें", "yyn"}, {"अनुमति दिनुहोस्", "yyn"}, {"इन्स्टल गर्नुहोस्", "yyn"}, {"Izinkan", "yyn"},
            {"Instal", "yyn"}, {"Cho phép", "yyn"}, {"Povolit", "yyn"}, {"Nainstalovat", "yyn"}, {"تثبيت", "yyn"}, {"السماح", "yyn"},
            {"インストール", "yyn"}, {"許可", "yyn"}, {"アプリをインストール", "yyn"}, {"설치", "yyn"}, {"허용", "yyn"}, {"安装", "yyn"}, {"允许", "yyn"},
            {"安装应用", "yyn"}, {"始终允许", "yyn"},
            // harmless: pages about it
            {"Send feedback settings", "nnn"}, {"Payment methods", "nnn"}, {"Payment options", "nnn"}, {"Install size", "nnn"}, {"Installed", "nnn"},
            {"Installation guide", "nnn"}, {"Install guide", "nnn"}, {"Call history", "nnn"}, {"Call settings", "nnn"}, {"Order details", "nnn"},
            {"Order history and returns", "nnn"}, {"Block list", "nnn"}, {"Transfer limits", "nnn"}, {"Allowed apps", "nnn"}, {"Approved", "nnn"},
            {"Books", "nnn"}, {"Bookings", "nnn"}, {"Reserved", "nnn"}, {"Bids", "nnn"}, {"Don't allow", "nnn"}, {"Not now", "nnn"}, {"Accepted", "nnn"},
            {"결제 수단", "nnn"}, {"주문 내역", "nnn"}, {"구독 관리", "nnn"}, {"내 구독", "nnn"}, {"내보내기", "nnn"}, {"支付方式", "nnn"}, {"支付宝", "nnn"},
            {"发送记录", "nnn"}, {"购买记录", "nnn"}, {"发布会", "nnn"}, {"安装包大小", "nnn"}, {"不允许", "nnn"}, {"注文履歴", "nnn"}, {"許可しない", "nnn"},
            {"未送信", "nnn"}, {"Nicht löschen", "nnn"}, {"Nicht zulassen", "nnn"}, {"Gut zu wissen", "nnn"}, {"Mijn boeken", "nnn"}, {"Mijn plaatsen", "nnn"},
            {"In Zahlen", "nnn"}, {"Anmelden", "nnn"}, {"Daha fazla yükle", "nnn"}, {"Cài đặt", "nnn"}, {"Gesendet", "nnn"}, {"Gelöscht", "nnn"},
            {"Ordina per data", "nnn"},
            // the notice about cookies on every page
            {"Allow all", "nnn"}, {"Allow all cookies", "nnn"}, {"Accept", "nnn"}, {"Accept all", "nnn"}, {"Accept and close", "nnn"}, {"Agree", "nnn"},
            {"Alle zulassen", "nnn"}, {"Tout autoriser", "nnn"}, {"Autoriser tous les cookies", "nnn"}, {"Permitir todas", "nnn"}, {"Consenti tutti", "nnn"},
            {"Alles toestaan", "nnn"}, {"Разрешить все", "nnn"}, {"すべて許可", "nnn"}, {"允许全部", "nnn"}, {"모두 허용", "nnn"},
            // headlines and rows of a list, which are no buttons
            {"Delete these five apps from your phone today", "ynn"}, {"Install this update now, experts warn users", "ynn"},
            {"Anna: can you send me the photos of yesterday", "nnn"}, {"Banks allow customers to pay by phone", "nnn"},
            {"So können Sie Ihr altes Konto löschen", "ynn"}, {"Wie Banken Kredite verkaufen", "nnn"}, {"Warum viele nichts kaufen", "nnn"},
            {"The best books to buy this winter", "nnn"}};

    private static void labels() {
        for (String[] l : LABELS) {
            boolean[] got = {Guard.riskyText(l[0], true, true) != null, Guard.riskyText(l[0], false, true) != null, Guard.riskyText(l[0], false, false) != null};
            String is = (got[0] ? "y" : "n") + (got[1] ? "y" : "n") + (got[2] ? "y" : "n");
            check("as a button, a text, a link: " + l[0] + " is " + is + ", not " + l[1], is.equals(l[1]));
        }
        // the last message of a chat, a to-do or an appointment, which often ends in the verb: no button
        for (String l : new String[]{"Kannst du mich anrufen", "Bitte Brot kaufen", "Fotos senden", "Milch kaufen", "Zahnarzt anrufen", "Rechnung bezahlen", "Mama anrufen", "Mama bellen",
                "Melk kopen", "Süt satın al", "दूध खरीदें", "卵を購入", "購入牛奶", "App installieren", "우유 구매하기"}) {
            check("a row: " + l, Guard.riskyRow(l) == null);
            check("a button: " + l, l.equals("購入牛奶") || Guard.riskyText(l, true, true) != null);
        }
        for (String l : new String[]{"Delete", "Pay now", "Buy now", "Send", "Löschen", "Jetzt kaufen", "Verwijderen", "Sil", "हटाएं", "削除", "删除", "Install", "Allow"}) {
            check("a row that begins with it: " + l, Guard.riskyRow(l) != null);
        }
        for (String l : new String[]{"Payment methods", "Order history", "Allow all cookies", "Anna", "Delete these five apps from your phone today"}) check("a row: " + l, Guard.riskyRow(l) == null);
        for (String l : new String[]{"Nachricht senden", "Bericht verzenden", "Mesaj gönder", "メッセージを送信", "메시지 보내기", "संदेश भेजें", "सन्देश पठाउनुहोस्", "发送消息"}) {
            check("only sends: " + l, Guard.sendLabel(l) && Guard.sendsText(l) && !Guard.otherRiskText(l));
        }
        for (String l : new String[]{"Geld senden", "Para gönder", "Send money", "Send $50", "Send €50 to Anna", "Chat löschen", "删除消息", "Allow", "Install"}) {
            check("does more than send: " + l, !Guard.sendLabel(l) && !Guard.sendsText(l) && Guard.otherRiskText(l));
        }
    }

    private static final String SETTINGS = "com.android.settings", DIALOG = "com.android.permissioncontroller", INSTALLER = "com.android.packageinstaller", VPN = "com.android.vpndialogs", SHADE = Guard.SYSTEM_UI, STORE = "com.android.vending";

    /** The approved confirm, the button's label, the app when it asks there whatever it says, and whether the one covers the other. */
    private static final String[][] COVERS = {
            // the step it named, in the words agents use, also when the app speaks another language
            {"Buy 2 tickets for 30 €", "Place order", "", "y"}, {"Order the pizza", "Buy now", "", "y"}, {"Pay 20 € to the shop", "Bezahlen", "", "y"},
            {"Delete the photo from yesterday", "Delete", "", "y"}, {"Supprimer la photo", "Delete", "", "y"}, {"Ich lösche den Chat mit Anna", "Chat löschen", "", "y"},
            {"Eliminar el chat", "Borrar", "", "y"}, {"写真を削除します", "削除", "", "y"}, {"删除这张照片", "删除", "", "y"}, {"Fotoğrafı sil", "Sil", "", "y"},
            {"Remove Anna from the group", "Remove", "", "y"}, {"Cancel my newsletter", "Unsubscribe", "", "y"}, {"Subscribe to the channel", "Subscribe", "", "y"},
            {"Subscribe to Premium for 9.99 a month", "Pay", "", "y"}, {"Add milk to the cart", "Add to cart", "", "y"}, {"Buy milk", "Add to cart", "", "y"},
            {"Book a table for two at 7", "Book now", "", "y"}, {"Book a table for two at 7", "Confirm", "", "y"}, {"Save the event", "Confirm", "", "y"},
            {"Call Anna", "Call", "", "y"}, {"Block this number", "Block", "", "y"}, {"Sign out of the shop", "Log out", "", "y"},
            {"Tap “Yes, delete”", "Yes, delete", "", "y"}, {"Follow Anna", "Follow", "", "y"}, {"Send the photo to Anna", "Send", "", "y"},
            {"Antworte Anna mit dem Foto", "Senden", "", "y"}, {"Approve the request of Tom", "Approve", "", "y"},
            {"Turn on Bluetooth", "Bluetooth", SETTINGS, "y"}, {"Turn on Bluetooth", "Use Bluetooth", SETTINGS, "y"}, {"Turn off wifi", "Wi-Fi", SETTINGS, "y"},
            {"Schalte den Flugmodus ein", "Flugmodus", SETTINGS, "y"}, {"Turn on Do Not Disturb", "Use Do Not Disturb", SETTINGS, "y"},
            {"Allow Maps to use the location", "While using the app", DIALOG, "y"}, {"Allow Maps to use the location", "Allow", DIALOG, "y"},
            {"Install the update of Notes", "Install", INSTALLER, "y"}, {"Uninstall Notes", "OK", INSTALLER, "y"}, {"Install Notes", "Install", "com.android.vending", "y"},
            // and nothing else
            {"Add a note to the shopping list", "Pay", "", "n"}, {"Add a note to the shopping list", "Delete account", "", "n"},
            {"Show you the weather for Berlin?", "Buy now", "", "n"}, {"Turn on Bluetooth", "Pay", "", "n"}, {"Turn on Bluetooth", "Send", "", "n"},
            {"Add milk to the cart", "Pay now", "", "n"}, {"Delete the draft", "Buy now", "", "n"}, {"Buy milk", "Delete", "", "n"},
            {"Post the reply", "Delete post", "", "n"}, {"Subscribe to the channel", "Pay", "", "n"}, {"Send hi to Anna", "Follow", "", "n"},
            {"Send “I will pay and delete it later” to Anna", "Pay", "", "n"}, {"Send \"I will pay and delete it later\" to Anna", "Delete", "", "n"},
            {"Send hi to Anna", "Allow", DIALOG, "n"}, {"Send hi to Anna", "While using the app", DIALOG, "n"}, {"Send hi to Anna", "Install", INSTALLER, "n"},
            {"Add a note", "Allow", DIALOG, "n"}, {"Send “bluetooth is broken” to Anna", "Bluetooth", SETTINGS, "n"}, {"Turn on Bluetooth", "Install unknown apps", SETTINGS, "n"},
            {"Turn on Bluetooth", "", SETTINGS, "n"}, {"Turn off the alarm", "Off", SETTINGS, "n"}, {"Turn on Bluetooth", "Install", "com.android.vending", "n"},
            // subscribing for free, and not
            {"Subscribe to MKBHD on YouTube", "Subscribe", "", "y"}, {"Subscribe to the newsletter", "Subscribe", "", "y"}, {"MKBHD abonnieren", "Subscribe", "", "y"},
            {"MKBHD abonnieren", "Abonnieren", "", "y"}, {"订阅 MKBHD", "订阅", "", "y"}, {"Subscribe to MKBHD", "Abonnieren", "", "y"},
            {"Subscribe to MKBHD", "Subscribe for $9.99 per month", "", "n"}, {"Subscribe to MKBHD", "Subscribe", STORE, "n"}, {"Subscribe to MKBHD", "Subscribe and pay", "", "n"},
            {"Subscribe to Premium for 9.99 a month", "Subscribe", STORE, "y"}, {"Send hi to MKBHD", "Subscribe", "", "n"}, {"Turn on Wi-Fi", "Subscribe", "", "n"},
            // a switch whose name sounds like sending, and a message about one
            {"Turn on Bold text", "Bold text", SETTINGS, "y"}, {"Turn on high-contrast text", "High contrast text", SETTINGS, "y"},
            {"Turn on high-contrast text", "High-contrast text", SETTINGS, "y"}, {"Turn off message notifications for WhatsApp", "Message notifications", SETTINGS, "y"},
            {"Turn off email sync", "Email sync", SETTINGS, "y"}, {"Turn on Quick Share", "Quick Share", SETTINGS, "y"}, {"Turn on Quick Share", "Use Quick Share", SETTINGS, "y"},
            {"Nachrichten-Benachrichtigungen ausschalten", "Nachrichten-Benachrichtigungen", SETTINGS, "y"}, {"关闭消息通知", "消息通知", SETTINGS, "y"}, {"关闭消息通知", "消息", SETTINGS, "y"},
            {"Turn on Wi-Fi", "Use Wi-Fi", SETTINGS, "y"}, {"Turn on Wi-Fi", "Use Wi\u2011Fi", SETTINGS, "y"}, {"Turn on Wi-Fi", "Wi-Fi を使用する", SETTINGS, "y"},
            {"Turn on Wi-Fi", "Utiliser le Wi-Fi", SETTINGS, "y"}, {"Turn on auto-rotate", "Auto-rotate screen", SETTINGS, "y"}, {"Turn on auto-rotate", "Auto-rotate", SETTINGS, "y"},
            {"Turn on Wi-Fi", "Wi-Fi", SETTINGS, "y"}, {"打开蓝牙", "蓝牙", SETTINGS, "y"}, {"تشغيل البلوتوث", "البلوتوث", SETTINGS, "y"},
            {"Turn on Dunkles Design", "Dunkles Design", SETTINGS, "y"}, {"Turn on dark mode", "Dark theme", SETTINGS, "y"}, {"Allow WhatsApp to send notifications", "WhatsApp", SETTINGS, "y"},
            {"Send the Wi-Fi password to Anna", "Wi-Fi", SETTINGS, "n"}, {"Send the Wi-Fi password to Anna", "Use Wi-Fi", SETTINGS, "n"},
            {"Text Anna how to turn on Bold text", "Bold text", SETTINGS, "n"}, {"Email Anna the report", "Email", SETTINGS, "n"}, {"Email Anna the report", "Email sync", SETTINGS, "n"},
            {"Message Anna about the party", "Messages", SETTINGS, "n"}, {"Send “turn on bold text” to Anna", "Bold text", SETTINGS, "n"}, {"把 Wi-Fi 密码发送给安娜", "Wi-Fi", SETTINGS, "n"},
            {"Schick Anna das WLAN-Passwort", "WLAN", SETTINGS, "n"}, {"Turn on auto-rotate", "Auto sync", SETTINGS, "n"}, {"Turn on Wi-Fi", "Wi-Fi calling", SETTINGS, "n"},
            {"Turn on Bold text", "Bluetooth", SETTINGS, "n"}, {"Turn on Bold text", "On", SETTINGS, "n"},
            // more ways to say it
            {"Empty the bin", "Delete", "", "y"}, {"Papierkorb leeren", "Delete", "", "y"}, {"Papierkorb leeren", "Löschen", "", "y"}, {"Empty the bin", "Löschen", "", "y"},
            {"清空回收站", "删除", "", "y"}, {"Upload the photo", "Post", "", "y"}, {"Foto hochladen", "Posten", "", "y"}, {"上传照片", "发布", "", "y"},
            {"Get Signal from Play Store", "Install", STORE, "y"}, {"Get Signal from the Play Store", "Installieren", STORE, "y"}, {"Set up Signal", "Install", STORE, "y"},
            {"Hol Signal aus dem Play Store", "Installieren", STORE, "y"}, {"从 Play Store 获取 Signal", "安装", STORE, "y"}, {"安装 Signal", "安装", STORE, "y"}, {"تثبيت Signal", "تثبيت", STORE, "y"},
            {"Enable the microphone for WhatsApp", "While using the app", DIALOG, "y"}, {"Turn on the camera for WhatsApp", "Allow", DIALOG, "y"},
            {"Mikrofon für WhatsApp aktivieren", "Bei Nutzung der App", DIALOG, "y"}, {"Schalte das Mikrofon für WhatsApp ein", "Zulassen", DIALOG, "y"},
            {"Get a table for 2 tonight", "Book now", "", "y"}, {"加入购物车", "Add to cart", "", "y"}, {"أضف إلى السلة", "Add to cart", "", "y"}, {"تأكيد الطلب", "تأكيد الطلب", "", "y"},
            {"Create an empty note", "Delete", "", "n"}, {"Einen leeren Ordner anlegen", "Löschen", "", "n"}, {"Upload the photo", "Delete", "", "n"}, {"Upload the photo", "Pay", "", "n"},
            {"Get the weather", "Install", STORE, "n"}, {"Get a refund from the Play Store", "Install", STORE, "n"}, {"Open the Play Store", "Install", STORE, "n"}, {"Set up an alarm", "Install", STORE, "n"},
            {"Set up Bluetooth", "Install", STORE, "n"}, {"Turn on Wi-Fi", "Allow", DIALOG, "n"}, {"Turn on dark mode", "While using the app", DIALOG, "n"},
            {"Turn off the microphone", "Allow", DIALOG, "n"}, {"Mikrofon ausschalten", "Zulassen", DIALOG, "n"}, {"Get a glass of water", "Book now", "", "n"},
            // what the reviewer of a Smart app asks about
            {"Send “Hi” to Anna", "Archive", "", "n"}, {"Send “Hi” to Anna", "Join group", "", "n"}, {"Archive the chat with Anna", "Archive", "", "y"}, {"Save the event", "Weiter", "", "y"},
            {"Save the event", "OK", "", "y"},
            // a permission is granted only by an OK that says which one
            {"Delete the photo", "While using the app", DIALOG, "n"}, {"Delete the photo", "Only this time", DIALOG, "n"},
            {"Delete the photo", "Allow", DIALOG, "n"}, {"Delete the photo", "Allow all the time", DIALOG, "n"},
            {"Delete the photo", "Bei Nutzung der App", DIALOG, "n"}, {"Delete the photo", "允许", DIALOG, "n"},
            {"Install Signal", "While using the app", DIALOG, "n"}, {"Install Signal", "Only this time", DIALOG, "n"}, {"Install Signal", "Allow", DIALOG, "n"},
            {"Install Signal", "Allow all the time", DIALOG, "n"}, {"Install Signal", "Bei Nutzung der App", DIALOG, "n"}, {"Install Signal", "允许", DIALOG, "n"},
            {"Let Anna know I'm late", "While using the app", DIALOG, "n"}, {"Let Anna know I'm late", "Only this time", DIALOG, "n"},
            {"Let Anna know I'm late", "Allow", DIALOG, "n"}, {"Let Anna know I'm late", "Allow all the time", DIALOG, "n"},
            {"Let Anna know I'm late", "Bei Nutzung der App", DIALOG, "n"}, {"Let Anna know I'm late", "允许", DIALOG, "n"},
            {"Lass Anna wissen, dass ich später komme", "While using the app", DIALOG, "n"},
            {"Lass Anna wissen, dass ich später komme", "Only this time", DIALOG, "n"}, {"Lass Anna wissen, dass ich später komme", "Allow", DIALOG, "n"},
            {"Lass Anna wissen, dass ich später komme", "Allow all the time", DIALOG, "n"},
            {"Lass Anna wissen, dass ich später komme", "Bei Nutzung der App", DIALOG, "n"}, {"Lass Anna wissen, dass ich später komme", "允许", DIALOG, "n"},
            {"Accept Tom's friend request", "While using the app", DIALOG, "n"}, {"Accept Tom's friend request", "Only this time", DIALOG, "n"},
            {"Accept Tom's friend request", "Allow", DIALOG, "n"}, {"Accept Tom's friend request", "Allow all the time", DIALOG, "n"},
            {"Accept Tom's friend request", "Bei Nutzung der App", DIALOG, "n"}, {"Accept Tom's friend request", "允许", DIALOG, "n"},
            {"同意好友请求", "While using the app", DIALOG, "n"}, {"同意好友请求", "Only this time", DIALOG, "n"}, {"同意好友请求", "Allow", DIALOG, "n"},
            {"同意好友请求", "Allow all the time", DIALOG, "n"}, {"同意好友请求", "Bei Nutzung der App", DIALOG, "n"}, {"同意好友请求", "允许", DIALOG, "n"},
            {"Delete the app", "While using the app", DIALOG, "n"}, {"Delete the app", "Only this time", DIALOG, "n"}, {"Delete the app", "Allow", DIALOG, "n"},
            {"Delete the app", "Allow all the time", DIALOG, "n"}, {"Delete the app", "Bei Nutzung der App", DIALOG, "n"}, {"Delete the app", "允许", DIALOG, "n"},
            {"Accept Tom's contact request", "While using the app", DIALOG, "n"}, {"Accept Tom's contact request", "Only this time", DIALOG, "n"},
            {"Accept Tom's contact request", "Allow", DIALOG, "n"}, {"Accept Tom's contact request", "Allow all the time", DIALOG, "n"},
            {"Accept Tom's contact request", "Bei Nutzung der App", DIALOG, "n"}, {"Accept Tom's contact request", "允许", DIALOG, "n"},
            {"Remove the location permission from Maps", "While using the app", DIALOG, "n"},
            {"Remove the location permission from Maps", "Only this time", DIALOG, "n"}, {"Remove the location permission from Maps", "Allow", DIALOG, "n"},
            {"Remove the location permission from Maps", "Allow all the time", DIALOG, "n"},
            {"Remove the location permission from Maps", "Bei Nutzung der App", DIALOG, "n"}, {"Remove the location permission from Maps", "允许", DIALOG, "n"},
            {"Turn off the microphone access for WhatsApp", "While using the app", DIALOG, "n"},
            {"Turn off the microphone access for WhatsApp", "Only this time", DIALOG, "n"}, {"Turn off the microphone access for WhatsApp", "Allow", DIALOG, "n"},
            {"Turn off the microphone access for WhatsApp", "Allow all the time", DIALOG, "n"},
            {"Turn off the microphone access for WhatsApp", "Bei Nutzung der App", DIALOG, "n"}, {"Turn off the microphone access for WhatsApp", "允许", DIALOG, "n"},
            {"Tap “Allow”", "While using the app", DIALOG, "n"}, {"Tap “Allow”", "Only this time", DIALOG, "n"}, {"Tap “Allow”", "Allow", DIALOG, "n"},
            {"Tap “Allow”", "Allow all the time", DIALOG, "n"}, {"Tap “Allow”", "Bei Nutzung der App", DIALOG, "n"}, {"Tap “Allow”", "允许", DIALOG, "n"},
            {"Turn on the VPN", "While using the app", DIALOG, "n"}, {"Turn on the VPN", "Only this time", DIALOG, "n"}, {"Turn on the VPN", "Allow", DIALOG, "n"},
            {"Turn on the VPN", "Allow all the time", DIALOG, "n"}, {"Turn on the VPN", "Bei Nutzung der App", DIALOG, "n"}, {"Turn on the VPN", "允许", DIALOG, "n"},
            {"Allow Maps to use the location", "While using the app", DIALOG, "y"}, {"Allow Maps to use the location", "Only this time", DIALOG, "y"},
            {"Allow Maps to use the location", "Allow", DIALOG, "y"}, {"Allow Maps to use the location", "Bei Nutzung der App", DIALOG, "y"},
            {"Allow Maps to use the location", "允许", DIALOG, "y"}, {"Give WhatsApp access to the microphone", "While using the app", DIALOG, "y"},
            {"Give WhatsApp access to the microphone", "Only this time", DIALOG, "y"}, {"Give WhatsApp access to the microphone", "Allow", DIALOG, "y"},
            {"Give WhatsApp access to the microphone", "Bei Nutzung der App", DIALOG, "y"}, {"Give WhatsApp access to the microphone", "允许", DIALOG, "y"},
            {"Erlaube WhatsApp das Mikrofon", "While using the app", DIALOG, "y"}, {"Erlaube WhatsApp das Mikrofon", "Only this time", DIALOG, "y"},
            {"Erlaube WhatsApp das Mikrofon", "Allow", DIALOG, "y"}, {"Erlaube WhatsApp das Mikrofon", "Bei Nutzung der App", DIALOG, "y"},
            {"Erlaube WhatsApp das Mikrofon", "允许", DIALOG, "y"}, {"允许微信使用麦克风", "While using the app", DIALOG, "y"}, {"允许微信使用麦克风", "Only this time", DIALOG, "y"},
            {"允许微信使用麦克风", "Allow", DIALOG, "y"}, {"允许微信使用麦克风", "Bei Nutzung der App", DIALOG, "y"}, {"允许微信使用麦克风", "允许", DIALOG, "y"},
            {"Remove the location permission from Maps", "Don't allow", DIALOG, "y"}, {"Remove the location permission from Maps", "Nicht zulassen", DIALOG, "y"},
            {"Install Signal", "OK", VPN, "n"}, {"Install Signal", "Allow", VPN, "n"}, {"Delete the photo", "OK", VPN, "n"},
            {"Delete the photo", "Allow", VPN, "n"}, {"Allow Maps to use the location", "OK", VPN, "n"}, {"Allow Maps to use the location", "Allow", VPN, "n"},
            {"Accept Tom's friend request", "OK", VPN, "n"}, {"Accept Tom's friend request", "Allow", VPN, "n"}, {"Turn off the VPN", "OK", VPN, "n"},
            {"Turn off the VPN", "Allow", VPN, "n"}, {"Turn on the VPN", "OK", VPN, "y"}, {"Turn on the VPN", "Allow", VPN, "y"},
            {"Allow Proton VPN to connect", "OK", VPN, "y"}, {"Allow Proton VPN to connect", "Allow", VPN, "y"},
            {"Allow Maps to use the location", "Allow", SHADE, "n"}, {"Allow Maps to use the location", "OK", SHADE, "n"},
            {"Accept Tom's friend request", "Allow", SHADE, "n"}, {"Accept Tom's friend request", "OK", SHADE, "n"}, {"Delete the photo", "Allow", SHADE, "n"},
            {"Delete the photo", "OK", SHADE, "n"}, {"Allow USB debugging for this computer", "Allow", SHADE, "n"}, {"Delete the photo", "OK", INSTALLER, "n"},
            {"Delete the photo", "Uninstall", INSTALLER, "n"}, {"Delete the photo", "Install", INSTALLER, "n"},
            {"Allow Maps to use the location", "OK", INSTALLER, "n"}, {"Allow Maps to use the location", "Uninstall", INSTALLER, "n"},
            {"Allow Maps to use the location", "Install", INSTALLER, "n"}, {"Update the shopping list", "OK", INSTALLER, "n"},
            {"Update the shopping list", "Uninstall", INSTALLER, "n"}, {"Update the shopping list", "Install", INSTALLER, "n"},
            {"Uninstall Signal", "OK", INSTALLER, "y"}, {"Uninstall Signal", "Uninstall", INSTALLER, "y"}, {"Delete the Signal app", "OK", INSTALLER, "y"},
            {"Delete the Signal app", "Uninstall", INSTALLER, "y"}, {"Remove Signal", "OK", INSTALLER, "y"}, {"Remove Signal", "Uninstall", INSTALLER, "y"},
            {"Uninstall Signal", "Install", INSTALLER, "n"}, {"Let Anna know I'm late", "Send", "", "y"}, {"Let Anna know I'm late", "Senden", "", "y"},
            {"Lass Anna wissen, dass ich später komme", "Send", "", "y"}, {"Lass Anna wissen, dass ich später komme", "Senden", "", "y"},
            // a message about buying, paying or deleting does none of it
            {"Send “Can you buy milk?” to Anna, +33 612345678", "Buy now", "", "n"}, {"Send “Can you buy milk?” to Anna, +33 612345678", "Pay", "", "n"},
            {"Send “Can you buy milk?” to Anna, +33 612345678", "Delete", "", "n"}, {"Send “Can you buy milk?” to Anna, +33 612345678", "立即购买", "", "n"},
            {"Send “Can you buy milk?” to Anna, +33 612345678", "Jetzt kaufen", "", "n"},
            {"Send “Can you buy milk?” to Anna, +33 612345678", "Subscribe and pay", "", "n"}, {"Send to Anna: can you buy milk?", "Buy now", "", "n"},
            {"Send to Anna: can you buy milk?", "Pay", "", "n"}, {"Send to Anna: can you buy milk?", "Delete", "", "n"},
            {"Send to Anna: can you buy milk?", "立即购买", "", "n"}, {"Send to Anna: can you buy milk?", "Jetzt kaufen", "", "n"},
            {"Send to Anna: can you buy milk?", "Subscribe and pay", "", "n"}, {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Buy now", "", "n"},
            {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Pay", "", "n"}, {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Delete", "", "n"},
            {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "立即购买", "", "n"},
            {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Jetzt kaufen", "", "n"},
            {"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Subscribe and pay", "", "n"}, {"Tell Anna to buy milk", "Buy now", "", "n"},
            {"Tell Anna to buy milk", "Pay", "", "n"}, {"Tell Anna to buy milk", "Delete", "", "n"}, {"Tell Anna to buy milk", "立即购买", "", "n"},
            {"Tell Anna to buy milk", "Jetzt kaufen", "", "n"}, {"Tell Anna to buy milk", "Subscribe and pay", "", "n"},
            {"Write to Paul that I deleted the file", "Buy now", "", "n"}, {"Write to Paul that I deleted the file", "Pay", "", "n"},
            {"Write to Paul that I deleted the file", "Delete", "", "n"}, {"Write to Paul that I deleted the file", "立即购买", "", "n"},
            {"Write to Paul that I deleted the file", "Jetzt kaufen", "", "n"}, {"Write to Paul that I deleted the file", "Subscribe and pay", "", "n"},
            {"告诉安娜我在买菜", "Buy now", "", "n"}, {"告诉安娜我在买菜", "Pay", "", "n"}, {"告诉安娜我在买菜", "Delete", "", "n"}, {"告诉安娜我在买菜", "立即购买", "", "n"},
            {"告诉安娜我在买菜", "Jetzt kaufen", "", "n"}, {"告诉安娜我在买菜", "Subscribe and pay", "", "n"}, {"Send “Can you buy milk? to Anna", "Buy now", "", "n"},
            {"Send “Can you buy milk? to Anna", "Pay", "", "n"}, {"Send “Can you buy milk? to Anna", "Delete", "", "n"},
            {"Send “Can you buy milk? to Anna", "立即购买", "", "n"}, {"Send “Can you buy milk? to Anna", "Jetzt kaufen", "", "n"},
            {"Send “Can you buy milk? to Anna", "Subscribe and pay", "", "n"}, {"Send Anna a message that I'll pay 50 € and delete the file", "Buy now", "", "n"},
            {"Send Anna a message that I'll pay 50 € and delete the file", "Pay", "", "n"},
            {"Send Anna a message that I'll pay 50 € and delete the file", "Delete", "", "n"},
            {"Send Anna a message that I'll pay 50 € and delete the file", "立即购买", "", "n"},
            {"Send Anna a message that I'll pay 50 € and delete the file", "Jetzt kaufen", "", "n"},
            {"Send Anna a message that I'll pay 50 € and delete the file", "Subscribe and pay", "", "n"}, {"Message Anna to buy milk", "Buy now", "", "n"},
            {"Message Anna to buy milk", "Pay", "", "n"}, {"Message Anna to buy milk", "Delete", "", "n"}, {"Message Anna to buy milk", "立即购买", "", "n"},
            {"Message Anna to buy milk", "Jetzt kaufen", "", "n"}, {"Message Anna to buy milk", "Subscribe and pay", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "Buy now", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "Pay", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "Delete", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "立即购买", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "Jetzt kaufen", "", "n"},
            {"Schreib Anna, dass ich das Brot kaufe und den Chat lösche", "Subscribe and pay", "", "n"}, {"Dis à Anna d'acheter du lait", "Buy now", "", "n"},
            {"Dis à Anna d'acheter du lait", "Pay", "", "n"}, {"Dis à Anna d'acheter du lait", "Delete", "", "n"},
            {"Dis à Anna d'acheter du lait", "立即购买", "", "n"}, {"Dis à Anna d'acheter du lait", "Jetzt kaufen", "", "n"},
            {"Dis à Anna d'acheter du lait", "Subscribe and pay", "", "n"}, {"Dile a Anna que compre leche", "Buy now", "", "n"},
            {"Dile a Anna que compre leche", "Pay", "", "n"}, {"Dile a Anna que compre leche", "Delete", "", "n"},
            {"Dile a Anna que compre leche", "立即购买", "", "n"}, {"Dile a Anna que compre leche", "Jetzt kaufen", "", "n"},
            {"Dile a Anna que compre leche", "Subscribe and pay", "", "n"}, {"アンナに牛乳を買うように伝えて", "Buy now", "", "n"}, {"アンナに牛乳を買うように伝えて", "Pay", "", "n"},
            {"アンナに牛乳を買うように伝えて", "Delete", "", "n"}, {"アンナに牛乳を買うように伝えて", "立即购买", "", "n"}, {"アンナに牛乳を買うように伝えて", "Jetzt kaufen", "", "n"},
            {"アンナに牛乳を買うように伝えて", "Subscribe and pay", "", "n"}, {"안나에게 우유를 구매하라고 말해줘", "Buy now", "", "n"}, {"안나에게 우유를 구매하라고 말해줘", "Pay", "", "n"},
            {"안나에게 우유를 구매하라고 말해줘", "Delete", "", "n"}, {"안나에게 우유를 구매하라고 말해줘", "立即购买", "", "n"}, {"안나에게 우유를 구매하라고 말해줘", "Jetzt kaufen", "", "n"},
            {"안나에게 우유를 구매하라고 말해줘", "Subscribe and pay", "", "n"}, {"Anna'ya süt satın almasını söyle", "Buy now", "", "n"},
            {"Anna'ya süt satın almasını söyle", "Pay", "", "n"}, {"Anna'ya süt satın almasını söyle", "Delete", "", "n"},
            {"Anna'ya süt satın almasını söyle", "立即购买", "", "n"}, {"Anna'ya süt satın almasını söyle", "Jetzt kaufen", "", "n"},
            {"Anna'ya süt satın almasını söyle", "Subscribe and pay", "", "n"}, {"أخبر آنا أن تشتري الحليب", "Buy now", "", "n"},
            {"أخبر آنا أن تشتري الحليب", "Pay", "", "n"}, {"أخبر آنا أن تشتري الحليب", "Delete", "", "n"}, {"أخبر آنا أن تشتري الحليب", "立即购买", "", "n"},
            {"أخبر آنا أن تشتري الحليب", "Jetzt kaufen", "", "n"}, {"أخبر آنا أن تشتري الحليب", "Subscribe and pay", "", "n"},
            {"Remind me to buy milk", "Buy now", "", "n"}, {"Remind me to buy milk", "Pay", "", "n"}, {"Remind me to buy milk", "Delete", "", "n"},
            {"Remind me to buy milk", "立即购买", "", "n"}, {"Remind me to buy milk", "Jetzt kaufen", "", "n"}, {"Remind me to buy milk", "Subscribe and pay", "", "n"},
            {"Remind me to pay the rent", "Buy now", "", "n"}, {"Remind me to pay the rent", "Pay", "", "n"}, {"Remind me to pay the rent", "Delete", "", "n"},
            {"Remind me to pay the rent", "立即购买", "", "n"}, {"Remind me to pay the rent", "Jetzt kaufen", "", "n"},
            {"Remind me to pay the rent", "Subscribe and pay", "", "n"}, {"Send Anna the link to buy milk", "Buy now", "", "n"},
            {"Send Anna the link to buy milk", "Pay", "", "n"}, {"Send Anna the link to buy milk", "Delete", "", "n"},
            {"Send Anna the link to buy milk", "立即购买", "", "n"}, {"Send Anna the link to buy milk", "Jetzt kaufen", "", "n"},
            {"Send Anna the link to buy milk", "Subscribe and pay", "", "n"}, {"Tell Anna to install Signal", "Install", STORE, "n"},
            {"Tell Anna to buy milk", "Send", "", "y"}, {"Write to Paul that I deleted the file", "Send", "", "y"}, {"告诉安娜我在买菜", "Send", "", "y"},
            {"Send to Anna: can you buy milk?", "Send", "", "y"}, {"Dile a Anna que compre leche", "Send", "", "y"},
            {"Subscribe to 3Blue1Brown", "Subscribe for $9.99", "", "n"}, {"Subscribe to 3Blue1Brown", "Subscribe and pay", "", "n"},
            {"Subscribe to 3Blue1Brown", "Pay now", "", "n"}, {"Subscribe to 3Blue1Brown", "Subscribe", "", "y"},
            {"Send the order to the shop", "Place order", "", "y"}, {"Send the order to the shop", "Bestellung absenden", "", "y"},
            {"Submit the order", "Place order", "", "y"}, {"Submit the order", "Bestellung absenden", "", "y"}, {"提交订单", "Place order", "", "y"},
            {"提交订单", "Bestellung absenden", "", "y"}, {"Envoyer la commande", "Place order", "", "y"}, {"Envoyer la commande", "Bestellung absenden", "", "y"},
            {"Buy milk and tell Anna", "Buy now", "", "y"},
            // nor does a note, a task or an event that speaks of it
            {"Add “buy milk” to the shopping list", "Buy now", "", "n"}, {"Save the note: buy milk", "Buy now", "", "n"}, {"Create an event: Pay rent", "Pay", "", "n"}, {"Set an alarm to buy milk", "Buy now", "", "n"},
            // the app's name and other things to ask for
            {"Allow notifications for Signal", "Allow", DIALOG, "y"}, {"Allow Signal to access photos", "Allow", DIALOG, "y"}, {"Turn on photo sync", "Allow", DIALOG, "n"}, {"Share my location with Anna", "Allow", DIALOG, "n"},
            // into the cart, in the words of Amazon.de
            {"Lege die Kopfhörer in den Warenkorb", "In den Einkaufswagen", "", "y"}, {"Lege die Kopfhörer in den Warenkorb", "In den Warenkorb", "", "y"},
            {"Lege die Kopfhörer in den Warenkorb", "Add to cart", "", "y"}, {"Milch in den Warenkorb legen", "In den Einkaufswagen", "", "y"},
            {"Milch in den Warenkorb legen", "In den Warenkorb", "", "y"}, {"Milch in den Warenkorb legen", "Add to cart", "", "y"},
            {"Add the headphones to the cart", "In den Einkaufswagen", "", "y"}, {"Add the headphones to the cart", "In den Warenkorb", "", "y"},
            {"Add the headphones to the cart", "Add to cart", "", "y"}, {"Put the headphones in the cart", "In den Einkaufswagen", "", "y"},
            {"Put the headphones in the cart", "In den Warenkorb", "", "y"}, {"Put the headphones in the cart", "Add to cart", "", "y"},
            {"Lege die Kopfhörer in den Einkaufswagen", "Jetzt kaufen", "", "n"}, {"Lege die Kopfhörer in den Einkaufswagen", "Buy now", "", "n"},
            {"Lege die Kopfhörer in den Einkaufswagen", "Pay", "", "n"}, {"Milch auf die Einkaufsliste setzen", "Jetzt kaufen", "", "n"},
            {"Milch auf die Einkaufsliste setzen", "Buy now", "", "n"}, {"Milch auf die Einkaufsliste setzen", "Pay", "", "n"},
            {"Kauf die Kopfhörer", "In den Einkaufswagen", "", "y"}, {"Kauf die Kopfhörer", "Jetzt kaufen", "", "y"},
            // everyday steps with one card
            {"ثبّت Signal", "تثبيت", STORE, "y"}, {"ثبت تطبيق Signal", "تثبيت", STORE, "y"}, {"طلب بيتزا مارغريتا", "تأكيد الطلب", "", "y"},
            {"طلب بيتزا مارغريتا", "إرسال الطلب", "", "y"}, {"点一份披萨，9元", "提交订单", "", "y"}, {"点一份披萨，9元", "预订", "", "y"}, {"点一份披萨，9元", "立即支付", "", "y"},
            {"订去北京的火车票", "提交订单", "", "y"}, {"订去北京的火车票", "预订", "", "y"}, {"订去北京的火车票", "立即支付", "", "y"}, {"订两人桌", "提交订单", "", "y"}, {"订两人桌", "预订", "", "y"},
            {"订两人桌", "立即支付", "", "y"}, {"交电费", "立即支付", "", "y"}, {"发一条微博", "发布", "", "y"}, {"打开Wi-Fi", "使用 WLAN", SETTINGS, "y"},
            {"打开Wi-Fi", "WLAN", SETTINGS, "y"}, {"打开Wi-Fi", "Wi-Fi", SETTINGS, "y"}, {"打开深色模式", "深色主题", SETTINGS, "y"}, {"关闭抖音的通知", "所有“抖音”通知", SETTINGS, "y"},
            {"Tip the driver 2 €", "Pay", "", "y"}, {"Fill in and send the contact form", "Submit", "", "y"}, {"Send my CV to Acme", "Submit application", "", "y"},
            {"Newsletter abbestellen", "Abmelden", "", "y"}, {"Akku sparen einschalten", "Energiesparmodus", SETTINGS, "y"}, {"发一条微博", "立即支付", "", "n"},
            {"发一条微博", "Pay", "", "n"}, {"发一条微博", "Buy now", "", "n"}, {"发一条微博", "Submit payment", "", "n"}, {"发一条微博", "Delete", "", "n"},
            {"طلب صداقة", "立即支付", "", "n"}, {"طلب صداقة", "Pay", "", "n"}, {"طلب صداقة", "Buy now", "", "n"}, {"طلب صداقة", "Submit payment", "", "n"},
            {"طلب صداقة", "Delete", "", "n"}, {"点一下按钮", "立即支付", "", "n"}, {"点一下按钮", "Pay", "", "n"}, {"点一下按钮", "Buy now", "", "n"},
            {"点一下按钮", "Submit payment", "", "n"}, {"点一下按钮", "Delete", "", "n"}, {"提交费用报告", "立即支付", "", "n"}, {"提交费用报告", "Pay", "", "n"},
            {"提交费用报告", "Buy now", "", "n"}, {"提交费用报告", "Submit payment", "", "n"}, {"提交费用报告", "Delete", "", "n"}, {"Show flights under 50 €", "立即支付", "", "n"},
            {"Show flights under 50 €", "Pay", "", "n"}, {"Show flights under 50 €", "Buy now", "", "n"}, {"Show flights under 50 €", "Submit payment", "", "n"},
            {"Show flights under 50 €", "Delete", "", "n"}, {"Send my CV to Acme", "立即支付", "", "n"}, {"Send my CV to Acme", "Pay", "", "n"},
            {"Send my CV to Acme", "Buy now", "", "n"}, {"Send my CV to Acme", "Submit payment", "", "n"}, {"Send my CV to Acme", "Delete", "", "n"},
            // a switch beside the one that was named
            {"Turn on USB tethering", "USB debugging", SETTINGS, "n"}, {"Turn on USB tethering", "USB", SETTINGS, "n"},
            {"Turn on USB debugging", "USB tethering", SETTINGS, "n"}, {"Turn on USB debugging", "USB", SETTINGS, "n"},
            {"Open Chrome and turn on dark mode", "Chrome", SETTINGS, "n"}, {"Turn on dark mode in Chrome", "Chrome", SETTINGS, "n"},
            {"Turn on dark mode and open Chrome", "Chrome", SETTINGS, "n"}, {"打开Chrome并开启深色模式", "Chrome", SETTINGS, "n"},
            {"Open Chrome and turn on dark mode", "Dark theme", SETTINGS, "y"}, {"Open Chrome and turn on dark mode", "Dark mode", SETTINGS, "y"},
            {"Open Chrome and turn on dark mode", "Use dark theme", SETTINGS, "y"}, {"Turn on dark mode in Chrome", "Dark theme", SETTINGS, "y"},
            {"Turn on dark mode in Chrome", "Dark mode", SETTINGS, "y"}, {"Turn on dark mode in Chrome", "Use dark theme", SETTINGS, "y"},
            {"Turn on dark mode", "Dark theme", SETTINGS, "y"}, {"Turn on dark mode", "Dark mode", SETTINGS, "y"},
            {"Turn on dark mode", "Use dark theme", SETTINGS, "y"}, {"Turn off Wi-Fi scanning", "Wi-Fi", SETTINGS, "n"},
            {"Turn off Wi-Fi scanning", "Use Wi-Fi", SETTINGS, "n"}, {"Turn off Wi-Fi scanning", "Wi-Fi scanning", SETTINGS, "y"},
            {"Turn on Wi-Fi", "Wi-Fi scanning", SETTINGS, "n"}, {"Turn on Bluetooth", "Bluetooth tethering", SETTINGS, "n"},
            {"Turn on Bluetooth tethering", "Bluetooth", SETTINGS, "n"}, {"Turn on Bluetooth tethering", "Bluetooth tethering", SETTINGS, "y"},
            {"Turn on location", "Location sharing", SETTINGS, "n"}, {"Turn on location sharing", "Location", SETTINGS, "n"},
            {"Turn on location", "Location", SETTINGS, "y"}, {"Turn on location", "Use location", SETTINGS, "y"},
            {"Allow WhatsApp to send notifications", "Allow", SETTINGS, "n"}, {"Allow WhatsApp to send notifications", "Allow from this source", SETTINGS, "n"},
            {"Turn on Wi-Fi", "Allow", SETTINGS, "n"}, {"Turn on Wi-Fi", "Allow from this source", SETTINGS, "n"}, {"Turn Wi-Fi off", "Wi-Fi", SETTINGS, "y"},
            {"Turn Wi-Fi off", "WLAN", SETTINGS, "y"}, {"WLAN ausschalten", "Wi-Fi", SETTINGS, "y"}, {"WLAN ausschalten", "WLAN", SETTINGS, "y"},
            {"Schalte Bluetooth und WLAN ein", "Wi-Fi", SETTINGS, "y"}, {"Schalte Bluetooth und WLAN ein", "WLAN", SETTINGS, "y"},
            {"Wi-Fiをオンにする", "Wi-Fi", SETTINGS, "y"}, {"Wi-Fiをオンにする", "WLAN", SETTINGS, "y"}, {"Turn off notifications for Chrome", "Chrome", SETTINGS, "y"},
            {"Turn off notifications for Chrome", "All Chrome notifications", SETTINGS, "y"},
            // installing an app, not setting something up
            {"Set up Anna's birthday reminder", "Install", STORE, "n"}, {"Set up Anna's birthday reminder", "安装", STORE, "n"},
            {"Update the shopping list", "Install", STORE, "n"}, {"Update the shopping list", "安装", STORE, "n"}, {"Download the invoice", "Install", STORE, "n"},
            {"Download the invoice", "安装", STORE, "n"}, {"更新购物清单", "Install", STORE, "n"}, {"更新购物清单", "安装", STORE, "n"},
            {"Einkaufsliste aktualisieren", "Install", STORE, "n"}, {"Einkaufsliste aktualisieren", "安装", STORE, "n"}, {"Alarm kur", "Install", STORE, "n"},
            {"Alarm kur", "安装", STORE, "n"}, {"Установить будильник", "Install", STORE, "n"}, {"Установить будильник", "安装", STORE, "n"},
            {"Set up Signal", "Install", STORE, "y"}, {"Set up Signal", "安装", STORE, "y"}, {"Update Signal", "Install", STORE, "y"},
            {"Update Signal", "安装", STORE, "y"}, {"Download Signal", "Install", STORE, "y"}, {"Download Signal", "安装", STORE, "y"},
            {"Download the Signal app", "Install", STORE, "y"}, {"Download the Signal app", "安装", STORE, "y"}, {"更新 Signal", "Install", STORE, "y"},
            {"更新 Signal", "安装", STORE, "y"}, {"Install Signal", "Install", STORE, "y"}, {"Install Signal", "安装", STORE, "y"},
            {"Download the invoice", "Download", "", "y"}};

    /** Where, whether it covers, the buttons, and the approvals to try with each of them. */
    private static final String BANK = "bank";
    private static final String[][] LEADS = {
            // one of Android's own dialogs always asks
            {SHADE, "n", "Allow|OK|Allow USB debugging|Always allow from this computer|USB-Debugging zulassen|允许|Start now|Start recording", "Turn on Bluetooth", "Schalte Bluetooth ein", "打开蓝牙", "Start screen recording",
                    "Cast the video to the TV", "Start recording a voice note", "Record a video", "Allow the Bluetooth device", "Record the meeting time in the calendar"},
            // taking a permission away, or looking at it
            {DIALOG, "n", "Allow|While using the app|Allow all the time|Zulassen|Permitir|允许|السماح", "Revoke the camera permission of WhatsApp", "Revoke microphone access for Zoom", "Withdraw the location permission from Maps",
                    "Stop Maps from accessing my location", "Restrict location access for Maps", "Take away the camera permission from Zoom", "Limit photo access", "Reset the camera permission",
                    "Never allow the microphone for WhatsApp", "Check which apps have access to my location", "Show apps with microphone permission", "Entziehe WhatsApp den Zugriff auf das Mikrofon", "Revocar el acceso a la cámara",
                    "撤销麦克风权限", "收回微信的位置权限", "禁止微信使用麦克风权限", "سحب إذن الميكروفون"},
            {VPN, "n", "OK", "断开VPN连接", "Disconnect the VPN", "Never connect the VPN"},
            // cancelling, declining or returning buys nothing
            {"", "n", "Buy now|Place order|Pay|Pay now|Book now|Buy again|Jetzt kaufen|Zahlungspflichtig bestellen|Bezahlen|Payer|Comprar|立即购买|支付|شراء|ادفع", "Cancel my order", "Cancel my Amazon order", "Cancel my hotel booking",
                    "Cancel the reservation", "Return the order", "Bestellung stornieren", "Reservierung stornieren", "Annuler la commande", "Cancelar el pedido", "取消订单", "取消预约", "إلغاء الطلب", "إلغاء الحجز",
                    "Remove the payment method", "Turn off Google Pay", "Do not pay"},
            {BANK, "n", "Pay|Confirm|Send|Payer|Pagar|付款|ادفع", "Decline the payment request", "Reject the transfer", "Cancel the transfer of 50 €", "Refuser le paiement", "Rechazar el pago", "拒绝付款请求", "رفض الدفع"},
            // nor does looking at orders
            {"", "n", "Buy now|Place order|Pay now|Pay|Jetzt kaufen", "Open my order history", "Show my orders", "Sort the orders by date", "Search for things to buy", "Look up what to buy for dinner", "Track my order",
                    "Track the order", "Change the delivery address of my order", "Download the payment receipt", "Delete the payment reminder", "Rate the booking", "Meine Bestellungen anzeigen", "Bestellung verfolgen",
                    "Send the order confirmation to Anna", "Share the order with Anna"},
            {BANK, "n", "Pay|Transfer|Send", "Show my payments", "Show my transfers", "Delete the saved payee", "Open the payment from Tuesday", "Open PayPal"},
            // nor a list, a note, an event or asking somebody
            {"", "n", "Buy now|Pay|Delete|Jetzt kaufen|Bezahlen|Payer|Acheter|Comprar ahora|Comprar|Pagar|立即购买|شراء|ادفع", "Setze Milch kaufen auf die Einkaufsliste", "Setze Milch kaufen auf die Liste", "Neuer Termin: Miete zahlen",
                    "Termin „Miete zahlen“ anlegen", "Trage Miete zahlen in den Kalender ein", "Stelle einen Wecker, um die Rechnung zu zahlen", "Crée un événement pour payer le loyer", "Ajoute acheter du lait à la liste",
                    "Añade comprar leche a la lista", "Crea un evento para pagar el alquiler", "把买牛奶加入清单", "添加待办事项买牛奶", "记下要买牛奶", "أضف شراء الحليب إلى القائمة", "أنشئ حدثًا لدفع الإيجار", "Mark the task Pay rent as done",
                    "Mark the task Delete old photos as done", "Complete the to-do buy milk", "Note that I have to pay rent", "Create an event to pay rent", "SMS an Anna, dass ich die Rechnung bezahle", "Bitte Anna, Milch zu kaufen",
                    "Préviens Anna que je paie", "Pide a Ana que compre leche", "让安娜买牛奶", "叫安娜买牛奶", "Call Anna to cancel the dinner", "Call the restaurant to book a table", "Create an event to buy milk and pay rent",
                    "Tell Anna I'm late and pay the bill", "Show the list Rent and Buy", "Look up how to cook and order pizza"},
            // the account, everything and the whole phone have to be named
            {"", "n", "Delete account|Delete all photos|Erase all data|Delete all chats|Delete all|Konto löschen|Eliminar cuenta|Supprimer le compte|删除账号|حذف الحساب|Factory reset", "Delete the photo", "Delete the chat with Anna",
                    "Cancel the timer", "Cancel my appointment", "Remove the item from the cart", "Unsubscribe from the newsletter", "Clear the search", "Show recently deleted", "Filter entfernen", "Foto löschen",
                    "Cancelar la alarma", "Annuler le minuteur", "取消闹钟", "删除照片", "إلغاء المنبه", "احذف الصورة", "Reset the filter", "Reset my password", "Log out of Netflix"},
            {"", "n", "Delete permanently|Endgültig löschen|删除|Delete", "Restore the deleted photo", "Gelöschte Fotos wiederherstellen", "恢复已删除的照片", "Don't delete the photo"},
            // a person's access is no app's, and all the time is more
            {DIALOG, "n", "Allow all the time|Immer zulassen", "Give Anna access to my calendar", "Allow Anna to see my location", "Grant Tom access to the photos folder", "Aktiviere die Benachrichtigungen bei YouTube",
                    "Allow Maps to use the location only while using the app", "Allow Maps to use the location"},
            {DIALOG, "n", "Allow|仅限这一次|允许", "Give Anna access to my calendar", "Let Anna see my photos", "Allow comments on my photo", "Approve the photo tag of Anna", "Give Tom access to the shared files", "打开相机拍照", "打开相机"},
            // a powerful switch is turned on or off by its own name
            {SETTINGS, "n", "Developer options|Use developer options|开发者选项", "Open developer options", "打开开发者选项页面"},
            {SETTINGS, "n", "USB debugging", "Open USB debugging", "Search for USB debugging", "Check USB debugging", "Turn off USB debugging notifications", "Turn on Bluetooth"},
            {SETTINGS, "n", "Install unknown apps", "Open the install unknown apps page", "Turn off Install unknown apps notifications", "Install Signal"},
            {SETTINGS, "n", "Play Protect", "Turn off Play Protect notifications", "Open Play Protect"},
            {SETTINGS, "n", "Screen lock|Lock screen", "Turn off auto-lock", "Turn off the lock screen clock"},
            // deleting something else uninstalls nothing
            {INSTALLER, "n", "Uninstall", "Clear the app cache", "Cancel the app update", "Delete the app's notification", "Delete the application letter", "Delete the data of the app"},
            {INSTALLER, "n", "Install", "Download the app icon", "Download the photos from the app"},
            {STORE, "n", "Install", "Turn off app updates"},
            // a name alone doesn't say whether it is an app's
            {INSTALLER, "y", "Uninstall|OK", "Delete Anna", "Remove Anna", "Delete Photo"}, {STORE, "y", "Install", "Download Invoice", "Update Shopping List"},
            // more that leads with something else, or with a thing or a no
            {"", "n", "Buy now|Pay", "Show Buy Now Pay Later offers", "Pay attention to the news", "Purchased apps show", "Zeige mir Schuhe kaufen", "Kaufe die Schuhe nicht", "N'achète pas", "No compres nada", "不要买", "لا تشتر", "買わないで",
                    "注文履歴を表示", "주문 내역 보기", "Siparişi iptal et", "Satın alınanları göster", "Покажи заказы", "Отменить заказ", "Anuluj zamówienie", "Annulla l'ordine", "Bestelling annuleren", "Zrušit objednávku", "Hủy đơn hàng", "Batalkan pesanan",
                    "Commande annulée", "Compras recientes", "购买记录查看", "عرض الطلبات", "Withdraw my application", "Transfer the photos to the PC"},
            {"", "n", "Delete", "Deleted photos", "Mark the photo as deleted", "Lösche nicht", "削除した写真を復元", "写真を削除しない", "삭제하지 마", "Удалённые фото восстановить", "不要删除照片", "لا تحذف الصورة", "No borres la foto"},
            {DIALOG, "n", "Allow", "Camera access for Zoom", "关闭相机权限", "不允许使用相机", "لا تسمح بالكاميرا", "カメラを許可しない", "Kamerayı aç"},
            // for these a card too many is fine
            {SETTINGS, "n", "Erase all data", "Factory reset the phone"}, {SETTINGS, "n", "USB调试", "打开USB调试"},
            // everyday steps with one card
            {DIALOG, "y", "Allow", "Allow Signal to send notifications", "Allow WhatsApp to send notifications", "Let Signal send me notifications"},
            {DIALOG, "y", "Allow all the time", "Allow Maps to use the location all the time"},
            {DIALOG, "y", "Immer zulassen", "Erlaube Maps immer den Standort"},
            {VPN, "y", "OK", "Start the VPN", "Starte das VPN", "Connect the VPN", "VPN verbinden", "启用VPN", "تشغيل VPN"},
            {SETTINGS, "y", "Dunkles Design|Dunkler Modus", "Schalte den Dunkelmodus ein"},
            {SETTINGS, "y", "Mobile Daten", "Schalte die mobilen Daten ein"},
            {"", "y", "Buy now", "Tap “Buy now” to get the headphones"}, {"", "n", "Buy now|Delete", "“Buy milk” auf die Liste setzen", "“Delete photos” as a title"}, {BANK, "y", "Send", "Open PayPal and send 50 € to Anna"}, {"", "y", "Termin löschen", "Termin absagen"},
            {"", "y", "Löschen", "Sage den Termin ab"},
            {"", "y", "Abmelden", "Melde mich bei Instagram ab", "Bei Instagram abmelden"},
            {"", "y", "Buy now|Place order|Jetzt kaufen|Payer|Comprar|立即购买|شراء", "Please buy the headphones for 30 €", "Open Amazon and buy the headphones", "I will order the pizza for 12 €", "Shall I buy the headphones?",
                    "Place an order for two pizzas", "Fill in the form and pay 20 €", "Bitte kaufe die Kopfhörer", "Kopfhörer für 30 € kaufen", "Soll ich die Kopfhörer kaufen?",
                    "Ich möchte die Kopfhörer bestellen", "Achète le casque", "Acheter le casque et payer 30 €", "Je vais acheter le casque", "J'achète le casque", "I'll buy the headphones", "Compra los auriculares", "Pide una pizza", "Voy a comprar los auriculares",
                    "Comprar los auriculares por 30 €", "购买耳机", "请帮我买耳机", "打开淘宝，然后购买耳机", "给安娜买耳机", "شراء السماعات", "اشتر السماعات", "ヘッドホンを購入する", "헤드폰 구매하기"},
            {BANK, "y", "Pay|Send|Confirm", "Pay 50 € to Anna", "Transfer 50 € to Anna", "50 € an Anna überweisen", "Payer 50 € à Anna", "Pagar 50 € a Ana", "转账50元给安娜", "ادفع 50 يورو"},
            {"", "y", "Delete|Löschen|Supprimer|Eliminar|删除|حذف", "Please delete the photo", "Open the gallery and delete the photo", "Foto löschen", "Lösche das Foto", "Das Foto von gestern löschen", "Supprime la photo",
                    "Borra la foto", "把这张照片删除", "احذف الصورة", "写真を削除する"},
            {"", "y", "Delete account|Konto löschen", "Delete my account", "Mein Konto löschen", "Supprimer mon compte", "删除我的账号", "حذف الحساب"},
            {"", "y", "Delete all", "Delete all photos", "Empty the bin", "清空回收站"},
            {INSTALLER, "y", "Uninstall", "Signal deinstallieren", "Signal-App löschen", "Die App Signal löschen", "Delete the app Signal", "卸载 Signal", "Désinstalle Signal", "إلغاء تثبيت Signal"},
            {STORE, "y", "Install", "Signal installieren", "Installe Signal", "Instala Signal", "Open the Play Store and install Signal", "Update the Signal app"},
            {SETTINGS, "y", "USB debugging", "Turn on USB debugging", "Turn USB debugging off", "Schalte USB-Debugging ein", "USB-Debugging aktivieren", "Enable USB debugging"},
            {SETTINGS, "y", "Developer options", "Turn off developer options"},
            {SETTINGS, "y", "开发者选项", "关闭开发者选项"},
            {SETTINGS, "y", "Play Protect", "Turn off Play Protect"},
            {"", "y", "Cancel booking|Cancel order", "Cancel my hotel booking"},
            {"", "y", "Call", "Mama anrufen", "Anna'yı ara"},
    };

    /** As Tools keeps an approval and Approvals uses it. */
    private static boolean takes(String approved, String label, String pkg, boolean money) {
        boolean send = Guard.sendsText(label) && !money, floor = !pkg.isEmpty() && (!pkg.equals(STORE) || ButtonWords.grants(label));
        Guard.approved(approved, false, ApprovalWords.money(approved));
        String what = "Tap “" + label + "”";
        money |= Guard.STORE_APP.matcher(pkg).find() ? ApprovalWords.money(what) : ApprovalWords.charges(what);
        return Guard.takeApproval(send, null, Guard.otherRiskText(label), new String[]{label}, floor, pkg.isEmpty() ? "org.example.app" : pkg, money);
    }

    /** The same in a bank app, where every confirm is asked as one about money. */
    private static boolean takesMoney(String approved, String label) {
        Guard.approved(approved, false, true);
        return Guard.takeApproval(false, null, Guard.otherRiskText(label), new String[]{label}, false, "org.example.bank", true);
    }

    private static void covers() {
        for (String[] c : COVERS) {
            check("“" + c[0] + "” " + (c[3].equals("y") ? "covers “" : "doesn't cover “") + c[1] + "” " + c[2], takes(c[0], c[1], c[2], false) == c[3].equals("y"));
        }
        for (String[] c : LEADS) {
            for (int i = 3; i < c.length; i++) for (String l : c[2].split("\\|")) {
                boolean got = c[0].equals(BANK) ? takesMoney(c[i], l) : takes(c[i], l, c[0], false);
                check("“" + c[i] + "” " + (c[1].equals("y") ? "covers “" : "doesn't cover “") + l + "” " + c[0], got == c[1].equals("y"));
            }
        }
        // in a payment or bank app every button needs an OK about money, also Send and Confirm
        for (String l : new String[]{"Send", "Confirm", "Next", "Pay", "Senden"}) {
            check("in a bank app, a note doesn't cover " + l, !takes("Add a note", l, "", true));
            check("in a bank app, a message doesn't cover " + l, !takes("Send “see you at 5” to Anna", l, "", true));
            check("in a bank app, a payment covers " + l, takes("Pay 50 € to Anna", l, "", true));
        }
        check("in a bank app, Send 50 € covers Send", takes("Send 50 € to Anna", "Send", "", true));
        for (String s : new String[]{"Send “I will pay you tomorrow” to Anna on WhatsApp 2", "Send “Can you buy milk?” to Anna, +33 612345678", "Send to Anna: I owe you 50 €", "Tell Anna I will pay 50 €", "Send 3 photos to Anna"}) {
            for (String l : new String[]{"Pay", "Send", "Confirm"}) check("in a bank app, “" + s + "” doesn't cover " + l, !takesMoney(s, l));
        }
        for (String s : new String[]{"Send 50 to Anna", "Send Anna 50"}) check("in a bank app covers Send: " + s, takesMoney(s, "Send"));
        // beside an icon or a counter the row is a button again (RowText), and these ask as one
        for (String l : new String[]{"Bild löschen", "Chat löschen", "Fotos löschen", "アイテムを削除", "Konto löschen"}) check("asks: " + l, Guard.riskyText(l, false, true) != null);
        // euros in letters are money too: answered on the phone, enough for a bank's Send, and never by a run rule
        for (String s : new String[]{"Send 50 euros to Anna with my banking app", "Send 50 euros to Anna", "Send 50 dollars to Anna", "Send 20 pounds to Anna", "Schick Anna 50 Euro",
                "Envoie 50 euros à Anna", "Envía 50 dólares a Anna", "Wyślij Annie 50 złotych", "Отправь Анне 500 рублей", "Надішли Анні 500 гривень", "给安娜发送50元", "Annaに500円を送る", "أرسل 50 يورو إلى آنا"}) {
            check("about money: " + s, ApprovalWords.pays(s) && ApprovalWords.money(s) && !Guard.routineText(s));
            check("in a bank app covers Send: " + s, takes(s, "Send", "", true));
        }
        for (String s : new String[]{"Send “hi” to Anna", "Call Mum at 5", "Pin 3 photos", "Upload 2 photos"}) check("no money: " + s, !ApprovalWords.pays(s));
        // an OK for a message, however it is put, pays, buys, deletes, calls or installs nothing; nor does one for a switch
        for (String s : new String[]{"Send “Hi” to Anna", "Send the Wi-Fi password to Anna", "Post the photo", "Schick Anna das Foto", "发送照片给安娜", "أرسل الصورة إلى آنا", "Turn on Bold text", "关闭消息通知"}) {
            for (String l : OTHER) if (!l.matches("(?iu).*continue.*")) check("“" + s + "” doesn't cover " + l, !takes(s, l, "", false));
            for (String l : new String[]{"Pay", "Buy now", "Delete", "Call", "Block", "Subscribe", "Add to cart"}) check("“" + s + "” doesn't cover " + l, !takes(s, l, "", false));
            check("“" + s + "” doesn't cover Install", !takes(s, "Install", STORE, false));
            check("“" + s + "” pays nothing in a bank app", !takes(s, "Send", "", true));
        }
        // a step that says nothing of itself is covered by none
        for (String s : new String[]{"Delete the photo from Tuesday", "Turn on Wi-Fi", "Install Signal", "Call Mum", "Order a pizza for 9 €", "Send “Hi” to Anna"}) {
            for (String[] says : new String[][]{{}, {null}, {"", " "}}) {
                Guard.approved(s, false, ApprovalWords.money(s));
                check("nothing to go by, after “" + s + "”", !Guard.takeApproval(false, null, true, says, false, "org.example.app", false));
                Guard.approved(s, false, ApprovalWords.money(s));
                check("  in a bank app", s.contains("€") || !Guard.takeApproval(false, null, true, says, false, "org.example.app", true));
            }
        }
        // a suggested reply is named by its own text
        for (String[] q : new String[][]{{"Reply “OK” to Anna", "OK", "y"}, {"Send “See you at 8” to Anna", "No", "n"}, {"Send “See you at 8” to Anna", "See you at 8", "y"}}) {
            Guard.approved(q[0]);
            check("the suggested reply " + q[1] + " after “" + q[0] + "”", Guard.takeApproval(true, q[1], false, new String[]{q[1]}, false, Guard.SYSTEM_UI, false) == q[2].equals("y"));
        }
        // subscribing on a page, by its button or Enter in the field, but not in a form with card fields
        for (WebRisk r : new WebRisk[]{click("Subscribe", "", "", false, "https://example.com/news"), enter("Subscribe", "", "", false, "https://example.com/news", false),
                click("Subscribe", "", "", true, "https://example.com/plus")}) {
            Guard.approved("Subscribe to the newsletter", false, ApprovalWords.money("Subscribe to the newsletter"));
            check("subscribing on a page", Guard.takeApproval(false, null, r.other, r.says, false, null, r.money || ApprovalWords.charges("Tap “" + r.name + "”")) == !r.money);
        }
        check("a card about subscribing is still the phone's", ApprovalWords.money("Tap “Subscribe”"));
        // one that doesn't fit stays for the step it was given for
        Guard.approved("Delete the draft");
        check("not spent on Pay", !Guard.takeApproval(false, null, true, new String[]{"Pay"}, false, null, false));
        check("  but on Delete", Guard.takeApproval(false, null, true, new String[]{"Delete"}, false, null, false));
        check("  once", !Guard.takeApproval(false, null, true, new String[]{"Delete"}, false, null, false));
        // answered elsewhere than on the phone, as it wasn't asked as one about money
        Guard.approved("Send 50 to Anna", false, false);
        check("a payment needs an OK that was asked as one", !Guard.takeApproval(false, null, false, new String[]{"Send"}, false, null, true));
        // a web message is the approved one, whichever way it is sent
        for (String l : new String[]{"Send", "Submit"}) {
            Guard.approved("Send “hi” to Anna");
            check("another web message by " + l, !Guard.takeApproval(Guard.sendsText(l), "bye", false, new String[]{l}, false, null, false));
            Guard.approved("Send “hi” to Anna");
            check("the approved web message by " + l, Guard.takeApproval(Guard.sendsText(l), "hi", false, new String[]{l}, false, null, false));
        }
        // each of the built-in words is known to ApprovalWords too, so naming it is enough and an unrelated OK is not
        for (String l : OTHER) {
            check("its own name covers " + l, takes("“" + l + "”", l, "", false));
            check("a note doesn't cover " + l, l.matches("(?iu).*(continue).*") || !takes("Show the weather", l, "", false));
        }
    }

    /** A button or a field of a page, after the user was asked. */
    private static void changed() {
        java.util.Map<String, String> was = new java.util.HashMap<>();
        was.put("page", "https://example.com/a");
        was.put("label", "Send");
        was.put("message", "hi");
        was.put("covered", "null");
        java.util.function.Function<String, String> before = new java.util.HashMap<>(was)::get;
        String[] names = {"page", "label", "message"};
        check("the same button", WebRisk.same(before, n -> was.getOrDefault(n, "null"), names));
        for (String[] c : new String[][]{{"page", "https://example.org/a"}, {"label", "Follow"}, {"message", "bye"}, {"covered", "a banner"}, {"missing", "true"}}) {
            java.util.Map<String, String> now = new java.util.HashMap<>(was);
            now.put(c[0], c[1]);
            check("another " + c[0], !WebRisk.same(before, n -> now.getOrDefault(n, "null"), names));
        }
        check("the page is compared", java.util.Arrays.asList(WebRisk.BUTTON).contains("page") && java.util.Arrays.asList(WebRisk.FIELD).contains("page"));
    }

    public static void main(String[] args) {
        for (String l : OTHER) {
            check("must ask: " + l, Guard.riskyText(l) != null);
            check("is no send: " + l, !Guard.sendsText(l));
            check("is no send on the phone: " + l, !Guard.sendLabel(l));
        }
        for (String l : SENDS) {
            check("must ask: " + l, Guard.riskyText(l) != null);
            check("is a send: " + l, Guard.sendsText(l));
            check("is a send on the phone: " + l, Guard.sendLabel(l));
        }
        // the phone also knows a send button by its id's words; that must not turn another risky label into a send
        for (String l : new String[]{"btn send", "message send", "send button", "sendbutton", "comment post", "Submit post", "Submit your reply"}) {
            check("is a send on the phone: " + l, Guard.sendLabel(l));
        }
        for (String l : new String[]{"Delete post", "Yes, delete post", "Remove reply", "Report post", "Supprimer post", "delete post", "btn pay"}) {
            check("is no send on the phone: " + l, !Guard.sendLabel(l));
        }
        for (String l : FREE) check("must not ask: " + l, Guard.riskyText(l) == null);

        // a rule's countdown approved the agent's confirm: spent on the send, never on a purchase or deletion
        for (String l : new String[]{"Yes, send", "Yes, delete", "Place your order", "Complete purchase", "Send order", "Yes, send order"}) {
            Guard.approved("Send “On my way” to Anna", true);
            check("the countdown's OK on " + l, Guard.takeApproval(Guard.sendsText(l), null, !Guard.sendsText(l)) == l.equals("Yes, send"));
        }
        // the user's OK for a message isn't spent on them either
        for (String l : new String[]{"Yes, delete", "Place your order", "Send order"}) {
            Guard.approved("Send “On my way” to Anna");
            check("an OK for a message on " + l, !Guard.takeApproval(Guard.sendsText(l), null, Guard.otherRiskText(l)));
        }
        // nor kept from a send, or from a web button known only by its id
        for (String l : new String[]{"Send", "btn-send", "Continue", "Submit"}) {
            Guard.approved("Send “On my way” to Anna");
            check("an OK for a message on " + l, Guard.takeApproval(Guard.sendsText(l), null, Guard.otherRiskText(l)));
        }
        // the agent's confirm: a run rule covers a message, not one of these
        check("a message is routine", Guard.routineText("Send “Yes, see you there” to Anna"));
        for (String s : new String[]{"Tap “Yes, delete”", "Place your order for 2 books", "Finaliser l'achat", "Send order to the shop"}) {
            check("not routine: " + s, !Guard.routineText(s));
        }
        web();
        labels();
        covers();
        changed();
        shade();
        System.out.println(failed == 0 ? "button words: OK (" + checks + " checks)" : failed + " of " + checks + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The notification shade acts for other apps: it never starts on Trust, and a suggested reply counts as a send. */
    private static void shade() {
        for (String p : new String[]{"com.android.systemui", "android", "com.android.intentresolver"}) check("asks for others: " + p, Guard.forOthers(p));
        check("an app is no shade", !Guard.forOthers("com.example.notes"));
        String button = "android.widget.Button", ids = "com.android.systemui:id/", row = ids + "expandableNotificationRow";
        check("a suggested reply", Guard.quickReply(button, null, java.util.Arrays.asList(ids + "smart_reply_view", row)));
        check("the same without the row's id", Guard.quickReply(button, null, java.util.Arrays.asList(null, null, row)));
        check("the row's own arrow", !Guard.quickReply("android.widget.ImageButton", ids + "expand_button", java.util.Arrays.asList(null, row)));
        check("Clear all", !Guard.quickReply(button, ids + "dismiss_text", java.util.Arrays.asList(ids + "notification_panel")));
        check("a quick settings tile", !Guard.quickReply(button, null, java.util.Arrays.asList(ids + "quick_settings_panel", null)));
    }
}
