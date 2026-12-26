package app.buddy.assistant;

import java.util.regex.Pattern;

/**
 * Where a button's risky word stands when it isn't its first one ("Nachricht senden", "メッセージを送信", "发送消息"), the words
 * that let something in (Install, Allow, Approve, Book), and the labels that only sound risky ("Payment methods"). Guard has
 * the words a label begins with. Plain Java, so tools/button-words-test.sh runs it on a computer.
 */
final class ButtonWords {
    private ButtonWords() {
    }

    /** Whole phrases that finish a purchase ("Place your order", "Complete purchase"). Their first word alone says nothing
     * ("Complete profile") or says send ("Submit order", which in other languages is "Send order"), so Guard.SEND leaves them out. */
    static final String BUYS = "send money|geld (?:senden|schicken|überweisen|overmaken|versturen)|para gönder|"
            + "(?:place|complete|finish|finali[sz]e|confirm|submit|send) (?:(?:your|my|the) )?(?:order|purchase|payment|checkout)|"
            + "(?:passer|finaliser|terminer|compléter|confirmer|valider|envoyer|effectuer) (?:(?:la|le|votre|ma|mon) |l['’])?(?:commande|achat|paiement)|"
            + "(?:passer|procéder) au paiement|"
            + "(?:bestellung|kauf|zahlung) (?:jetzt )?(?:abschließen|abschliessen|aufgeben|absenden|abschicken|senden|bestätigen)|"
            + "jetzt (?:zahlungspflichtig |kostenpflichtig )?(?:bestellen|bezahlen)|kostenpflichtig bestellen|"
            + "(?:realizar|finalizar|completar|tramitar|confirmar|enviar) (?:(?:el|la|tu|su|mi) )?(?:pedido|compra|pago|orden)|hacer (?:(?:el|tu|su|mi) )?(?:pedido|pago)|"
            + "(?:completa|concludi|finalizza|effettua|conferma|invia) (?:(?:il|il tuo|il mio) |l['’])?(?:ordine|acquisto|pagamento)|procedi al pagamento|"
            + "(?:finalizar|concluir|completar|confirmar|fazer|enviar|efetuar) (?:(?:o|a|seu|sua|meu|minha|o seu|a sua) )?(?:pedido|compra|pagamento|encomenda)|"
            + "(?:(?:je|uw|mijn) )?(?:bestelling|aankoop|betaling) (?:plaatsen|afronden|voltooien|bevestigen|verzenden|versturen)|nu bestellen|"
            + "(?:złóż|dokończ|sfinalizuj|zrealizuj|potwierdź|wyślij) (?:zamówienie|zakup|płatność)|"
            + "(?:оформить|завершить|разместить|подтвердить|отправить) (?:заказ|покупку|оплату|платеж|платёж)|"
            + "(?:оформити|завершити|розмістити|підтвердити|надіслати|відправити) (?:замовлення|покупку|оплату|платіж)|"
            + "sipariş(?:i|imi|ini|inizi) (?:ver|tamamla|onayla|gönder)|(?:alışverişi|satın almayı|ödemeyi) (?:tamamla|onayla|yap)|ödeme yap|"
            + "(?:अपना )?ऑर्डर (?:दें|पूरा करें|प्लेस करें)|खरीदारी पूरी करें|भुगतान पूरा करें|"
            + "(?:selesaikan|lakukan|konfirmasi|kirim) (?:pesanan|pembelian|pembayaran)|"
            + "ご?(?:注文|購入|お?支払い)を(?:確定|完了|送信)(?:する|します)?|今すぐ注文(?:する)?|"
            + "(?:지금|바로) (?:결제|구매|주문)(?:하기)?|구매 ?확정(?:하기)?|"
            + "(?:确认|完成|提交)(?:订单|下单|支付|付款|购买)|立即下单|"
            + "(?:إتمام|إكمال|تأكيد|إرسال|تقديم) (?:عملية )?(?:الطلب|الشراء|الدفع)|"
            + "(?:hoàn tất|xác nhận|gửi|tiến hành) (?:đơn hàng|đặt hàng|mua hàng|thanh toán)|"
            + "(?:dokončit|odeslat|potvrdit|zadat|provést) (?:objednávku|nákup|platbu)";

    private static final String END = "[^\\p{L}\\p{M}]*$", WORD = "(?iu)(?<![\\p{L}\\p{M}])";

    /** Opens a page or a list about it. */
    private static final Pattern PAGE = Pattern.compile("(?iu)^[^\\p{L}]*(?:"
            + "(?:payments?|orders?|calls?|reports?|block|transfers?|checkout) (?:\\p{L}+ )?(?:methods?|history|options|settings|preferences|details|info|information|"
            + "status|log|list|policy|schedule|summary|types?|forwarding|limits?)|purchase history|order history .*|"
            + "(?:send|post|share|call|report) (?:\\p{L}+ ){0,2}(?:settings|preferences)|"
            + "ordina per .*|platba (?:kartou|převodem)|"
            + ".*(?:내역|수단|목록|설정|방법|정보|기록|상세|조회|관리)"
            + ")[^\\p{L}]*$");

    /** The label says not to, or how or why. */
    private static final Pattern NOT = Pattern.compile(WORD + "(?:nicht|nie|wie|warum|wann|ohne|um|niet|nooit|hoe|waarom|zonder|nasıl|neden|asla|"
            + "कैसे|नहीं|मत|न|कसरी)(?![\\p{L}\\p{M}])");

    private static final String LAST_SEND = "(?:ab|ver)?senden|(?:ab|ver)?schicken|veröffentlichen|verzenden|versturen|publiceren|(?:bericht|reactie) plaatsen|"
            + "gönder|yayınla|paylaş|भेजें|पोस्ट करें|पठाउनुहोस्|पोस्ट गर्नुहोस्|प्रकाशित गर्नुहोस्|보내기|전송(?:하기)?|게시(?:하기)?";
    private static final String LAST_OTHER = "löschen|entfernen|kaufen|bezahlen|(?:jetzt|rechnung|betrag) zahlen|bestellen|überweisen|jetzt spenden|deinstallieren|blockieren|"
            + "melden|abonnieren|kündigen|anrufen|zurücksetzen|tout (?:supprimer|effacer)|"
            + "verwijderen|bevestigen|betalen|kopen|blokkeren|afrekenen|overmaken|bellen|rapporteren|deïnstalleren|(?:alles|geschiedenis|gegevens|cache|chat) wissen|"
            + "sil|öde|satın al|sipariş ver|kaldır|onayla|engelle|şikayet et|abone ol|havale et|"
            + "हटाएं|हटाएँ|मिटाएं|मिटाएँ|डिलीट करें|भुगतान करें|पेमेंट करें|खरीदें|ख़रीदें|ऑर्डर करें|कॉल करें|पुष्टि करें|ब्लॉक करें|रिपोर्ट करें|अनइंस्टॉल करें|"
            + "मेटाउनुहोस्|हटाउनुहोस्|डिलिट गर्नुहोस्|किन्नुहोस्|खरिद गर्नुहोस्|तिर्नुहोस्|भुक्तानी गर्नुहोस्|अर्डर गर्नुहोस्|कल गर्नुहोस्|पुष्टि गर्नुहोस्|"
            + "ब्लक गर्नुहोस्|रिपोर्ट गर्नुहोस्|"
            + "삭제(?:하기)?|차단(?:하기)?|송금(?:하기)?|이체(?:하기)?|결제하기|구매하기|주문하기|신고하기|구독하기|탈퇴(?:하기)?|전화 ?걸기";
    private static final String JA = "(?:を|から|に|で|へ|べて|全て|今すぐ)", SURU = "(?:する|します)?";
    /** Chinese: a verb with what it is done to ("发送消息"), but not what is about it ("发送记录", "支付方式"). */
    private static final String ZH = "(?iu)^[^\\p{L}]*(?:确认|确定|立即|马上|全部|批量|永久|彻底)?",
            ZH_ABOUT = "(?:后|时|中|了|的|于|成功|失败|记录|历史|设置|管理|方式|日期|状态|详情|列表|说明|须知|协议|规则|指南|流程|内容|信息|者|会|人|方|量|号|宝|码|密码|限额|渠道|结果|服务|权益)";

    private static final Pattern SENDS = Pattern.compile(WORD + "(?:" + LAST_SEND + ")" + END + "|" + JA + "(?:送信|投稿|公開)" + SURU + END
            + "|" + ZH + "(?:发送|发布|发表)(?!" + ZH_ABOUT + ")\\p{L}{0,8}" + END);
    private static final Pattern OTHER = Pattern.compile(WORD + "(?:" + LAST_OTHER + ")" + END
            + "|" + JA + "(?:削除|消去|購入|注文|支払う|決済|送金|予約|ブロック|通報|報告|アンインストール|解約|発信)" + SURU + END
            + "|" + ZH + "(?:删除|移除|清空|卸载|注销)(?!后|时|中|了|的|成功|失败)\\p{L}{0,8}" + END
            + "|" + ZH + "(?:支付|付款|购买|订购|转账|拨打|举报|拉黑|订阅)(?!" + ZH_ABOUT + ")\\p{L}{0,8}" + END);

    /** Lets something in or takes something on (İ is spelled out, as Android doesn't take it for an i). Not "Accept" and "Agree" by themselves: those are on every page's cookie notice. */
    private static final Pattern GRANTS_FIRST = Pattern.compile("(?iu)^[^\\p{L}]*(?:"
            + "install(?! (?:size|guides?|instructions?|info|date|location|history|options|settings|notes|steps)(?!\\p{L}))|(?:always )?allow|approve|authori[sz]e|"
            + "book (?:now|it|a|an|your|this|my|flights?|tickets?|rooms?|hotels?|appointment)|book(?=[^\\p{L}]*$)|reserve|place (?:(?:your|a|my) )?bid|bid now|"
            + "accept (?:(?:the|this|your|a|friend) )*(?:request|invite|invitation|offer|order|payment|transfer|call|bid|and (?:pay|install|order|buy))|"
            + "installer|(?:toujours )?autoriser|approuver|réserver|enchérir|accepter (?:la demande|l['’]invitation|l['’]offre|le paiement)|"
            + "installieren|(?:immer )?zulassen|(?:immer )?erlauben|genehmigen|autorisieren|jetzt (?:buchen|reservieren)|gebot abgeben|"
            + "instalar|permitir|aprobar|autorizar|reservar|pujar|installa|consenti|approva|autorizza|prenota|fai un['’]offerta|aprovar|dar lance|"
            + "installeren|toestaan|goedkeuren|autoriseren|nu boeken|reserveren|bod plaatsen|"
            + "zainstaluj|zezwól|zatwierdź|autoryzuj|zarezerwuj|licytuj|установить|разрешить|одобрить|авторизовать|забронировать|сделать ставку|"
            + "встановити|дозволити|схвалити|авторизувати|забронювати|зробити ставку|yükle|[iİ]zin ver|yetkilendir|rezervasyon yap|teklif ver|"
            + "instal|pasang|izinkan|setujui|pesan (?:tiket|kamar)|cài đặt ứng dụng|cho phép|phê duyệt|đặt (?:ngay|phòng|vé|chỗ)|"
            + "nainstalovat|instalovat|povolit|schválit|autorizovat|rezervovat|přihodit|تثبيت|السماح|سماح|الموافقة|موافقة|تفويض|احجز|حجز|تقديم عرض|"
            + "インストール" + SURU + "|(?:常に)?許可(?:する)?|承認(?:する)?|今すぐ予約|入札(?:する)?|設置|"
            + "설치(?:하기)?|(?:항상 )?허용(?:하기)?|승인(?:하기)?|예약하기|입찰(?:하기)?|"
            + "安装(?!包|说明|指南|教程|中|完成|失败|大小|后|量)\\p{L}{0,6}|(?:始终)?允许\\p{L}{0,6}|批准|授权|立即预订|预订|出价"
            + ")(?![\\p{L}\\p{M}])");
    /** The same with the verb last. */
    private static final Pattern GRANTS_LAST = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(?:installieren|zulassen|erlauben|genehmigen|jetzt buchen|installeren|toestaan|goedkeuren|[iİ]zin ver|uygulamayı yükle|"
            + "इंस्टॉल करें|अनुमति दें|स्वीकृति दें|मंज़ूरी दें|बुक करें|इन्स्टल गर्नुहोस्|स्थापना गर्नुहोस्|अनुमति दिनुहोस्|स्वीकृत गर्नुहोस्|बुक गर्नुहोस्|"
            + "설치(?:하기)?|허용(?:하기)?|승인(?:하기)?|예약하기)" + END + "|" + JA + "(?:インストール|許可|承認)" + SURU + END);
    /** A page's cookie notice: "Allow all", "Alle zulassen". */
    private static final Pattern COOKIES = Pattern.compile("(?iu)cookie|" + "(?<![\\p{L}\\p{M}])(?:all|alles?|tout|tous|toutes|todos?|todas?|tudo|tutt[ie]|selection|"
            + "wszystkie|все|всі|tümün\\p{L}*|vše|všechny|semua|tất cả|सभी|सबै|모두)(?![\\p{L}\\p{M}])|الكل|الجميع|すべて|全部");

    /** Those, and the other German and Dutch ones a step may end in ("Rechnung bezahlen", "VPN einschalten"). */
    private static final Pattern STEP_LAST = Pattern.compile(WORD + "(?:zahlen|leeren|buchen|reservieren|spenden|einkaufen|holen|stornieren|absagen|abbestellen|abmelden|"
            + "(?:ein|an|aus|ab)schalten|(?:de)?aktivieren|herunterladen|aktualisieren|verbinden|starten|boeken|reserveren|annuleren|(?:in|uit)schakelen|(?:aan|uit)zetten|bijwerken|downloaden)" + END);

    /** The verb a step ends in, or null. */
    static String lastVerb(String s) {
        for (Pattern p : new Pattern[]{STEP_LAST, OTHER, GRANTS_LAST}) {
            java.util.regex.Matcher m = p.matcher(s);
            if (m.find()) return m.group().replaceFirst("^" + JA, "");
        }
        return null;
    }

    /** Only opens a page about it ("Payment methods"), whatever word it begins with. */
    static boolean page(String s) {
        return PAGE.matcher(s).find();
    }

    /** Sends or posts, by a word that isn't the first. */
    static boolean sends(String s) {
        return SENDS.matcher(s).find() && !NOT.matcher(s).find();
    }

    /** Pays, buys, deletes…, by a word that isn't the first. */
    static boolean other(String s) {
        return OTHER.matcher(s).find() && !NOT.matcher(s).find();
    }

    /** Installs, allows, approves or books. */
    static boolean grants(String s) {
        return (GRANTS_FIRST.matcher(s).find() || GRANTS_LAST.matcher(s).find()) && !COOKIES.matcher(s).find() && !NOT.matcher(s).find();
    }

    /** Of those, by its first word. */
    static boolean grantsFirst(String s) {
        return GRANTS_FIRST.matcher(s).find() && grants(s);
    }
}
