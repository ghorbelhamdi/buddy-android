package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Is the button about to be pressed the one an approved confirm spoke of? The confirm is a sentence ("Buy 2 tickets for
 * 30 €"), the button a word or two ("Place order"), and the two may be in different languages, so they are compared by
 * what they do: send, pay, delete… A button that says nothing of the kind has to be named. To pay, delete, install, allow or
 * sign out, or for a powerful switch, the approval's own step has to lead with that (steps, leads): "Cancel the order" buys nothing.
 *
 * Plain Java that names only ApprovalOrder and ButtonWords, so tools/button-words-test.sh runs it on a computer.
 */
final class ApprovalWords {
    private ApprovalWords() {
    }

    /** What a text speaks of. The highest one is what a button does: "Delete post" deletes, "Send order" orders. */
    static final int SEND = 1, SUBSCRIBE = 2, ALLOW = 4, CALL = 8, CART = 16, PAY = 32, INSTALL = 64, BLOCK = 128, ACCOUNT = 256, DELETE = 512;

    /** Where the button is: a switch in Settings, a permission dialog, the one for a VPN, one of Android's own (always a card), an installer, or a store's Install. */
    static final int ANYWHERE = 0, SETTING = 1, PERMISSION = 2, VPN = 3, SYSTEM = 4, INSTALLER = 5, STORE_PAGE = 6;

    /** spaced: the beginnings of words, in the languages that put spaces between them; the rest may stand anywhere. */
    private static Pattern words(String spaced, String anywhere) {
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(?:" + spaced + ")|" + anywhere);
    }

    /** An article or the like before a noun, in Spanish, Portuguese and Italian. */
    private static final String THE = "(?:(?:el|la|los|las|le|gli|il|lo|i|o|a|os|as|una?|uma?|mis?|esta|este) )?";
    private static final String STORE = "(?:play store|google play|app store|f-?droid|galaxy store|appgallery|aurora store)";
    private static final String GET = "(?:get(?:ting)?(?!\\p{L})(?! (?:(?:a|my|the) )?(?:refund|help))|fetch|hole?n?(?!\\p{L})|besorg|obten|obtien|récup|prend|consig|consegu|ottien|otten|haal|halen|"
            + "weź|возьм|взят|получ|отрим|візьм|प्राप्त|dapatkan|ambil|lấy|získ|vezm|احصل|الحصول)", GET_ANYWHERE = "(?:入手|取得|받|获取)";
    private static final String NEAR = "[^.\\n]{0,60}";
    /** "Get Signal from the Play Store", in either order. */
    private static final String FROM_STORE = STORE + NEAR + "(?<!\\p{L})" + GET + "|" + STORE + NEAR + GET_ANYWHERE + "|" + GET_ANYWHERE + NEAR + STORE;

    /** An app's name to the end of the text: "Set up Signal", not "Set up Anna's birthday reminder". */
    private static final String NAME = "(?-i:\\p{Lu})[\\p{L}\\p{M}\\p{Nd}+\\&\\-]*(?: (?-i:\\p{Lu})[\\p{L}\\p{M}\\p{Nd}+\\&\\-]*){0,3}[.!?]?\\s*$";
    private static final String SET_UP = "set(?:ting)? up (?!bluetooth|wi-?fi|wlan|nfc)" + NAME;
    /** "Sag den Termin ab" cancels it. */
    private static final String OFF_IT = " (?:den|die|das|meine?n?|unsere?n?) (?:\\S+ ){1,3}ab(?!\\p{L})";
    /** What follows is a message's text ("Tell Anna to buy milk"), and in some languages what comes before. */
    private static final String TELL = "tell|writ|let (?:\\S+ ){1,4}know|ask(?:s|ing)?(?!\\p{L})|say(?:s|ing)?(?!\\p{L})|repl(?:y|ies)|tweet|post(?:s|ed|ing)?(?!\\p{L})|comment|"
            + "schreib|sag(?:e|en|t)?(?!\\p{L})(?!" + OFF_IT + ")|lass\\p{L}* (?:\\S+ ){1,4}wissen|frag(?:e|en|t)?(?!\\p{L})|antwort|beantwort|(?:sende|schick)\\p{L}* (?:\\S+ ){0,3}nachricht|"
            + "écri[rstv]|dis(?= à|-)|dire à|répon|demande[rz]? à|fai(?:s|re|tes) savoir|"
            + "escrib|escrev|d[ií](?:le|gale|zer|z|ga)(?!\\p{L})|decir|respond|av[ií]s[ae]|hazle saber|pregunt|pergunt|"
            + "scriv|dì|di(?:re|lle|gli)(?!\\p{L})|di['’]? a(?!\\p{L})|rispond|fa(?:i|re|lle|gli)? sapere|chiedi|"
            + "schrijf|zeg(?:gen)?(?!\\p{L})|vertel|antwoord|beantwoord|reageer|laat (?:\\S+ ){1,4}weten|vraag|"
            + "napisz|powiedz|odpowiedz|odpisz|zapytaj|daj znać|напи[шс]|скаж|сказат|ответ|спрос|сообщи(?:ть)?(?!\\p{L})|передай|"
            + "відпов|повідом(?:и|ити)(?!\\p{L})|запитай|napi[sš]|řekn|odpov|zeptej|dej vědět|tulis|balas|membalas|beri ?tahu|katakan|tanya|"
            + "söyle|haber ver|sor(?:un?)?(?!\\p{L})|बता|कह(?!ा)|भन|पूछ|mitteilen|"
            + "nói với|trả lời|nhắn|viết|hỏi|bảo(?! mật| vệ| hành)",
            TELL_ANYWHERE = "أخبر|اكتب|أبلغ|قل ل|رد على|اسأل|告诉|告知|转告|通知(?=[^，。]{1,8}(?:我|说))|回复|答复|写信|发(?:一?[条个])?(?:消息|短信|信息|微信|邮件)|留言|评论|问(?=[^题])|跟[^，。]{1,8}说|"
            + "伝え|知らせ|返信|返事|メッセージを送|전해|말해|알려|답장|답변|메시지를? ?보내";
    private static final Pattern TELLS = words(TELL, TELL_ANYWHERE);
    /** Those of them whose message comes first: what stands before is no step either. */
    private static final Pattern TOLD = words("söyle|yaz(?!\\p{L}*l)|mesaj\\p{L}* (?:at|gönder)|haber ver|cevap|yanıtla|sor(?:un?)?(?!\\p{L})|बता|कह|लिख|भन|जवाब|जवाफ|पूछ|संदेश भेज|सन्देश पठा|mitteilen",
            "伝え|知らせ|返信|返事|メッセージを送|전해|말해|알려|답장|답변|메시지를? ?보내");
    /** Hands over a thing, which may be an order or money. */
    private static final Pattern GIVES = words("sen[dt]|sending|shar(?:e|ing)|forward|submit|upload|publish|e?-?mail(?= (?-i:\\p{Lu}))|envo[iy]|partag|transmet|transf[ée]r|téléverse|"
            + "schick|(?:ab|ver)(?:send|schick)|teile|weiterleit|hochlad|veröffentlich|env[ií]|mand|compart|reenv|encaminh|public|invi|condivid|inoltr|pubblic|"
            + "verzend|verst(?:uu?r)|stuu?r|deel|delen|doorst|wy[sś][lł]|prze[sś]l|udostępn|opublik|отправ|посла|пошл|пере[сш]л|подел|опублик|"
            + "наді(?:сл|шл)|надсил|відправ|поділ|опублік|gönder|paylaş|yayınla|भेज|पठा|साझा|शेयर|kirim|mengirim|bagikan|gửi|chia sẻ|ode[sš]|po[sš]l|sdíl|přepo[sš]",
            "إرسال|ارسال|أرسل|ارسل|شارك|送信|送る|送り|送っ|共有|転送|보내|전송|공유|发送|发给|分享|转发|发布|发表|上传");
    /** A reminder or a note is no step of what it speaks of. */
    private static final Pattern NOTES = words("remind|erinner|rappel(?:le|er|ez)?(?!\\p{L})|recu[eé]rd|recordatorio|ricorda|promemoria|lembr|herinner|przypomn|напомн|нагада|hatırlat|याद दिल|सम्झाउ|"
            + "ingatkan|pengingat|nhắc|připom|(?:add|save|make|create|write|take|put|set|schedule) (?:(?:a|an|the|my|new) ){0,2}(?:\\p{L}+ )?(?:notes?|events?|tasks?|to-?dos?|appointments?|alarms?|timers?)(?!\\p{L})|"
            + "(?:add|put) .{1,80}? (?:to|on) (?:\\S+ ){0,2}(?:list|calendar|notes)(?!\\p{L})|notiere?|notiz|notatk|заметк|нотатк",
            "ذكّ?رن|تذكير|リマインド|リマインダー|미리 알림|提醒");

    // In each of Buddy's languages. Broad on purpose where a confirm's sentence is concerned: a word that is missing here
    // costs the user a second card.
    private static final Object[][] KINDS = {
            {SEND, words("sen[dt]|sending|post(?:s|ed|ing)?(?!\\p{L})|publi|tweet|repl(?:y|ies)|answer|shar(?:e|ing)|comment|messag|e-?mail|mail|forward|text(?!\\p{L})|writ|submit|tell|invit|"
                    + TELL + "|"
                    + "envo[iy]|répon|partag|écri|transmet|transf[ée]r|"
                    + "schick|(?:ab|ver)(?:send|schick)|poste[nt]?(?!\\p{L})|veröffentlich|antwort|teile|schreib|nachricht|kommentar|weiterleit|"
                    + "env[ií]|mand|respond|compart|escrib|mensaje|coment|reenv|escrev|mensagem|encaminh|"
                    + "invi|pubblic|rispon|condivid|scriv|messaggi|inoltr|"
                    + "verzend|verst(?:uu?r)|stu(?:u)?r|plaats|antwoord|beantwoord|deel|delen|schrijf|bericht|reageer|reactie|doorst|"
                    + "upload|hochlad|hochgelad|lade (?:\\S+ ){1,6}hoch(?!\\p{L})|téléverse|(?:mettre|mets) en ligne|"
                    + "sub(?:ir|e|o) " + THE + "(?:foto|v[ií]deo|imagen|archivo|documento)|carica(?:re)? " + THE + "(?:foto|video|immagin|file|documento)|"
                    + "carregar " + THE + "(?:foto|v[ií]deo|imagem|arquivo|ficheiro|documento)|prze[sś]l|wgra|wrzu|загруз\\p{L}* (?:фото|видео|файл|изображ|картин)|вылож|"
                    + "завантаж\\p{L}* (?:фото|відео|файл|зображ)|виклад|викла[сд]|(?:fotoğraf|video|dosya|resi?m)\\p{L}* yükle|अपलोड|unggah|mengunggah|"
                    + "tải (?:\\p{L}+ ){0,3}lên|nahr[aá]|"
                    + "wy[sś][lł]|opublik|odpowi|odpisz|udostępn|napisz|wiadomo|koment|"
                    + "отправ|опублик|ответ|подел|напи[шс]|сообщени|коммент|пере[сш]л|посла|пошл|"
                    + "наді(?:сл|шл)|надсил|відправ|опублік|відпов|поділ|повідомл|комент|"
                    + "gönder|paylaş|yayınla|yanıt|cevap|yaz|mesaj|yorum|[iİ]let|"
                    + "भेज|पोस्ट|जवाब|जवाफ|उत्तर|साझा|शेयर|संदेश|सन्देश|पठा|प्रकाशित|टिप्पणी|लिख|"
                    + "kirim|mengirim|balas|membalas|bagikan|membagikan|terbitkan|tulis|"
                    + "gửi|trả lời|đăng(?! nhập| ký| xuất)|chia sẻ|nhắn|bình luận|"
                    + "ode[sš]|po[sš]l|publik|zveřejn|sdíl|naps|napi[sš]|zpráv|přepo[sš]",
                    TELL_ANYWHERE + "|إرسال|ارسال|أرسل|ارسل|نشر|رد على|الرد|مشاركة|شارك|رسالة|"
                    + "送信|送る|送り|投稿|返信|返事|共有|公開|メッセージ|コメント|転送|보내|전송|게시|답장|답변|공유|메시지|댓글|"
                    + "رفع (?:ال)?(?:صور|ملف|فيديو)|アップロード|업로드|(?:사진|영상|파일|이미지)\\S* 올리|上传|"
                    + "发送|发给|发布|发表|发帖|回复|答复|分享|消息|评论|转发|留言|(?<![开研出])发一?[条个]")},
            {SUBSCRIBE, words("subscri|abonn|suscri|suscrí|abbon|iscri|assin(?:ar|e|a)(?!\\p{L})|inscrev|subskryb|подпи[сш]|підпи[сш]|abone|सदस्यता|"
                    + "berlangganan|đăng ký|odebír|předplat", "اشتراك|اشترك|購読|구독|订阅")},
            {ALLOW, words("allow|always allow|let(?!\\p{L})(?! (?:\\S+ ){1,4}know)|permi|grant|approv|authori[sz]|accept|agree|access|autoris|accord|approuv|laiss|"
                    + "erlaub|zulass|lass(?!\\p{L}* (?:\\S+ ){1,4}wissen)|genehmig|autorisier|akzept|zustimm|zugriff|berechtig|"
                    + "autoriz|aprob|acept|conced|acces|dej(?:a|ar|e)(?!\\p{L})|consent|accett|approv|lasci|aceit|acess|aprov|deix|"
                    + "toesta|toestem|goedkeur|autoriseer|toegang|zezw|pozw|zatwierd|akcept|zgod|dostęp|autoryz|"
                    + "разреш|одобр|прин[яи]|доступ|авториз|дозв|схвал|прийн|[iİ]zin|onayla|kabul|yetki|"
                    + "अनुमति|स्वीकार|स्वीकृ|मंज़ूर|मंजूर|izinkan|setuju|terima|cho phép|đồng ý|chấp nhận|phê duyệt|quyền|"
                    + "povol|schvál|přij|souhlas|přístup",
                    "السماح|سماح|اسمح|قبول|موافق|إذن|تفويض|許可|承認|同意|権限|アクセス|허용|승인|동의|권한|수락|允许|同意|授权|批准|接受|权限")},
            {CALL, words("call(?:s|ing)?(?!\\p{L})|phone|dial|appel|anruf|anzuruf|ruf|llam|chiam|lig(?:ar|a|ue)(?!\\p{L})|bel(?:len|t)?(?!\\p{L})|zadzwo|"
                    + "позвон|звон|дзвон|зателеф|ara(?!\\p{L})|कॉल|कल गर्|फोन|फ़ोन|telepon|gọi|zavol|vol(?:at|ám)(?!\\p{L})",
                    "اتصال|اتصل|発信|電話|전화|拨打|打电话|致电")},
            {CART, words("cart(?!\\p{L})|basket|trolley|to (?:\\p{L}+ )?bag(?!\\p{L})|panier|warenkorb|einkaufs(?:wagen|korb|tasche)|carrito|carrello|carrinho|winkelwagen|"
                    + "koszyk|корзин|кошик|sepet|कार्ट|keranjang|giỏ|koší", "السلة|カート|장바구니|购物车")},
            {PAY, words("get (?:me |us )?a table for|tisch für|table pour|mesa para|tavolo per|tafel voor|stolik (?:dla|na)|столик на|"
                    + "kişilik (?:bir )?masa|bàn cho|meja untuk|stůl pro|pay(?:s|ing|ments?)?(?!\\p{L})|buy(?:s|ing)?(?!\\p{L})|purchas|tip (?:the|my|our|your)(?!\\p{L})|(?<!in )order(?:s|ing)?(?!\\p{L})|check ?out(?!\\p{L})|transfer|donat|withdraw|"
                    + "top up|send money|(?<!the |a |this |my |your |his |her )book(?!\\p{L})|booking|reserv|bid(?!\\p{L})|rent(?!\\p{L})|"
                    + "paye|paie|achet|achèt|achat|command(?:e|er|ez|es)(?!\\p{L})|vire(?:r|z|ment|ments)?(?!\\p{L})|réserv|enchér|caisse|"
                    + "bezahl|zahl(?:e|en|ung|t)?(?!\\p{L})|kauf|einkauf(?!s(?:wagen|korb|tasche|liste|zettel))|bestell|überweis|spende|buch(?:e|en|ung)(?!\\p{L})|reservier|gebot|kasse|"
                    + "pag(?:a|o|os|ar|are|ue|amos|amento|amenti)(?!\\p{L})|compr(?:a|as|ar|are|e|o|i|amos|ando)(?!\\p{L})|pedi(?:r|do|dos)(?!\\p{L})|pid[ea](?!\\p{L}| a )|haz (?:el|un) pedido|encarg|"
                    + "don(?:a|ar|are|azione|ación)(?!\\p{L})|puj(?:a|ar)(?!\\p{L})|acquist|ordin(?:a|are|e|i|o)(?!\\p{L})|bonific|trasfer|prenot|offerta|"
                    + "encomend|doa(?:r|ção)(?!\\p{L})|lance(?!\\p{L})|"
                    + "beta(?:a)?l|kopen|koop|bestel|afrekenen|overma|donee?r|boek(?:en|ing)?(?!\\p{L})|bod(?!\\p{L})|"
                    + "zapła|płac|płatno|kup|zakup|zamów|zamaw|przel[ea]|rezerw|zarezerw|licytuj|"
                    + "оплат|заплат|плат[иеё]|куп[иле]|покуп|заказ|оформить|перев(?:ести|од|еди)|пожертв|заброни|брони|ставк|"
                    + "сплат|плат[иі]|купу|купив|замов|оформити|переказ|заброн|"
                    + "öde|satın|sipariş|hemen al|havale|bağış|rezerv|teklif ver|alışveriş|"
                    + "भुगतान|खरीद|ख़रीद|ऑर्डर|किन्|तिर्|अर्डर|भुक्तानी|खरिद|बुक|"
                    + "bayar|membayar|beli|membeli|pembelian|pembayaran|memesan|pesan (?:sekarang|tiket|kamar)|pesanan|donasi|tawar|"
                    + "thanh toán|mua|đơn hàng|đặt (?:hàng|mua|vé|phòng|chỗ|ngay)|chuyển tiền|chuyển khoản|trả tiền|"
                    + "zaplat|plat(?:ba|by|it|ím|bu)(?!\\p{L})|koup|nakoup|nákup|objedn|převe|převod|darovat|přisp|poklad|přiho",
                    "ادفع|دفع|احجز|شراء|اشتر|اطلب|الطلب|(?<!\\p{L})طلب (?:ال)?(?:بيتزا|طعام|وجبة|أكل|غداء|عشاء|فطور|قهوة|سيارة|تاكسي|توصيل)|تحويل الأموال|حجز|تبرع|سداد|تقديم عرض|"
                    + "支払|購入|買|注文|決済|送金|予約|振込|寄付|결제|구매|구입|주문|송금|이체|예약|"
                    + "支付|付款|付钱|付费|购买|买|下单|订单|订购|转账|预订|预约|捐|结账|"
                    + "点(?:一?[份杯]|外卖|餐|菜)|(?<![修签制校])订(?:[票餐房桌购去]|[一二两三四五六七八九十\\p{Nd}]+[人张间个份位])|(?<![提社外转上成])[交缴][^，。,.]{0,6}(?<![免消收])费")},
            {INSTALL, words(GET + NEAR + STORE + "|" + SET_UP + "|install|download|télécharg|herunterlad|descarg|scaric|baix(?:ar|e)|pobier|скача|завантаж|indir|डाउनलोड|unduh|tải|stáhn|updat|upgrad|instal|mettre à jour|mets à jour|aktualis|actualiz|aggiorn|bijwerk|zainstal|zaktual|установ|обнов|встанов|оновл|"
                    + "yükle|kur(?!\\p{L})|güncelle|इंस्टॉल|इन्स्टल|स्थापना|अपडेट|pasang|memasang|perbarui|cài (?!đặt(?! ứng))|cập nhật|nainstal|aktualiz",
                    FROM_STORE + "|تثبيت|ثبّ?ت|تحديث|تنزيل|ダウンロード|다운로드|下载|(?<!アン)インストール|アップデート|更新|설치|업데이트|安装")},
            {BLOCK, words("block|report|bloqu|signal|meld(?:e|en|ung)(?!\\p{L})|denunci|blocc|segnal|blokk|rapporteer|zablok|zgło|заблок|пожал|блок|поскарж|"
                    + "engelle|şikayet|bildir|ब्लॉक|ब्लक|रिपोर्ट|blokir|lapor|chặn|báo cáo|nahlás|blok",
                    "حظر|إبلاغ|ブロック|通報|報告|차단|신고|拉黑|举报|屏蔽")},
            {ACCOUNT, words("sign(?:ing)? ?out|log(?:ging)? ?out|(?:factory )?reset|deactivat|déconne|réinitialis|désactiv|abmeld|melde? (?:\\S+ ){1,4}ab(?!\\p{L})|zurücksetz|deaktivier|cerrar sesión|"
                    + "restablec|desactiv|disconne|esci(?!\\p{L})|reimpost|disattiv|sair(?!\\p{L})|redefin|desativ|uitlog|afmeld|wylog|zreset|dezaktyw|"
                    + "вый[тд]|сброс|вий[тд]|скину|çıkış|sıfırla|लॉग आउट|साइन आउट|रीसेट|keluar|đăng xuất|đặt lại|odhlá|deaktiv|obnovit tovární",
                    "تسجيل الخروج|إعادة ضبط|إعادة تعيين|ログアウト|リセット|初期化|로그아웃|초기화|退出|注销|重置|恢复出厂")},
            {DELETE, words("delet|remov|eras|clear|uninstall|unsend|unfriend|unfollow|discard|unsubscrib|cancel|wipe|trash|"
                    + "empty(?:ing)? (?:the|my|your|this|all|bin|junk|spam)(?!\\p{L})|(?<!einen |einem |keinen )leeren(?!\\p{L})|leere (?:den|die|das|meinen|meine|mein)(?!\\p{L})|geleert|"
                    + "vide[sz]? (?:la|le|les|ma|mon|mes)(?!\\p{L})|vacía|svuot|esvazi|leegmaken|leeg (?:de|het|mijn)(?!\\p{L})|opróżn|очист|спорожн|boşalt|खाली (?:कर|गर)|"
                    + "kosongkan|mengosongkan|dọn sạch|làm trống|vyprázdn|vysyp|"
                    + "supprim|effac|désinstall|désabonn|annul|vider|lösch|gelösch|entfern|deinstall|abbestell|kündig|stornier|absag|sage?" + OFF_IT + "|"
                    + "elimin|borr|desinstal|quit(?:ar|a|o)(?!\\p{L})|vaci|rimuov|disinstall|exclu[ia]|apag(?:ar|a|ue)(?!\\p{L})|"
                    + "verwijder|wis(?:sen)?(?!\\p{L})|usu[nńw]|skasuj|odinstal|anuluj|удал|отмен|стер|видал|скасу|"
                    + "sil(?:in|iyor|mek|me|eyim)?(?!\\p{L})|kaldır|हटा|मिटा|डिलीट|डिलिट|मेटा|अनइंस्टॉल|hapus|menghapus|xóa|xoá|gỡ|hủy|huỷ|"
                    + "sma[zž]|odstra|odeb(?:rat|er)|vyma[zž]|zruš",
                    "احذف|حذف|امسح|إزالة|إلغاء|مسح|إفراغ|أفرغ|تفريغ|空にする|비우기|비워|削除|消去|消す|取り消|キャンセル|アンインストール|解約|삭제|지우|지워|취소|제거|탈퇴|删|移除|清空|清除|卸载|取消")},
    };

    /** A button that says yes without saying to what ("Confirm", "Submit"), in the same languages. */
    private static final Pattern PLAIN = words("(?:confirm|conferm|submit|ok|okay|yes|continue|next|go|done|enter|valider|bestätig|absenden|bevestig|potwierdź|"
            + "подтверд|підтверд|onayla|पुष्टि|konfirmasi|xác nhận|potvrd|weiter|continuer|continuar)", "تأكيد|確定|確認|확인|확정|确认|确定|提交");

    /** Turning something on, and off. */
    private static final Pattern ON = words("(?:turn|switch)(?:ing)? (?:(?!off )\\S+ ){0,6}on(?!\\p{L})|enabl|activ|einschalt|anschalt|schalte? (?:\\S+ ){1,6}(?:ein|an)(?!\\p{L})|aktiv|"
            + "allum|enciend|encend|habilit|ativ|ligar?(?!\\p{L})|attiv|accend|abilit|inschakel|aanzet|(?:zet|schakel) (?:\\S+ ){1,6}(?:aan|in)(?!\\p{L})|włącz|включ|увімкн|ввімкн|"
            + "aç(?!ık)|etkin|चालू|सक्षम|सक्रिय|nyala|menyala|hidupkan|mengaktif|bật|kích hoạt|zapn|zapín", "تشغيل|شغّ?ل|تفعيل|فعّ?ل|オン|有効|켜|활성|打开|开启|启用"),
            OFF = words("(?:turn|switch)(?:ing)? (?:\\S+ ){0,6}off(?!\\p{L})|toggl|disabl|deactiv|ausschalt|abschalt|schalte? (?:\\S+ ){1,6}(?:aus|ab)(?!\\p{L})|deaktiv|désactiv|éteind|étein|"
            + "coupe|apag|desactiv|deshabilit|desativ|deslig|desabilit|disattiv|spegn|disabilit|uitschakel|uitzet|(?:zet|schakel) (?:\\S+ ){1,6}uit(?!\\p{L})|wyłącz|выключ|отключ|"
            + "вимкн|вимик|kapat|devre dışı|बंद|बन्द|अक्षम|निष्क्रिय|matikan|mematikan|nonaktif|menonaktif|tắt|vô hiệu|vypn|vypín|zaká", "إيقاف|أوقف|تعطيل|عطّ?ل|オフ|無効|끄|꺼|비활성|关闭|关掉|停用|禁用");
    /** What an app asks Android's leave for. */
    private static final Pattern LEAVE = words("mic(?!\\p{L})|mi[ck]r[oó]|микро|мікро|camera|kamera|c[aá]mara|caméra|appareil photo|fotocamera|câmera|камер|aparat|fotoaparát|"
            + "location|locali|standort|position|ubicaci|posizione|locatie|lokali|местополож|геолок|геопоз|місцезн|konum|lokasi|vị trí|poloh|contact|kontakt|contat|kontak|контакт|kişiler|rehber|danh bạ|"
            + "notif|benachricht|meld|powiadom|уведомл|сповіщ|bildirim|thông báo|oznámen|मा[इई]क|कैम|क्यामेरा|लोकेशन|स्थान|संपर्क|सम्पर्क|सूचना|नोटिफ|mikrofon",
            "الميكروفون|الكاميرا|الموقع|جهات الاتصال|الإشعارات|マイク|カメラ|位置|連絡先|通知|마이크|카메라|위치|연락처|알림|麦克风|相机|摄像头|联系人");
    /** The same, but in a setting's or a step's name these say little. */
    private static final Pattern LEAVE_MORE = words("photos?(?!\\p{L})|fotos?(?!\\p{L})|фото|videos?(?!\\p{L})|calend|kalend|календ|takvim|sms|storage|speicher|stockage|almacen|files|dateien|fichiers|nearby|"
            + "(?:physical |körperliche )?a[ck]tivit|phone calls?|make calls?|telefon|téléphon|teléfono", "照片|相册|日历|电话|短信|存储|写真|カレンダー|電話|사진|캘린더|전화|الصور|التقويم|الهاتف");
    /** Yes to somebody or something, which is no leave for an app. */
    private static final Pattern ACCEPT = words("(?:accept|agree|akzept|annehm|nimm|zustimm|accett|acept|aceit|akcept|zgod|прин[яи]|прийн|kabul|स्वीकार|setuju|terima|đồng ý|chấp nhận|přij|souhlas)\\p{L}*",
            "قبول|اقبل|موافق|承認|同意|승인|수락|동의|批准|接受");
    /** The word around a setting's name on its switch: "Use Wi-Fi". */
    private static final Pattern USE = Pattern.compile("(?iu)(?<!\\p{L})(?:use|on|off|verwenden|nutzen|benutzen|utiliser(?: l[ea]s?)?|usar|usa|gebruiken|używaj|użyj|использовать|використовувати|"
            + "kullan|gunakan|sử dụng|používat|použít|استخدام)(?!\\p{L})|का इस्तेमाल करें|का उपयोग करें|प्रयोग गर्नुहोस्|を使用(?:する)?|の使用|使用|사용");

    /** An amount of money. */
    static final Pattern AMOUNT = Pattern.compile("(?iu)[€$£¥₹₩₺₽₴₫฿]|(?<!\\p{L})(?:usd|eur|gbp|chf|inr|jpy|cny|pln|czk|zł|kč|руб|грн|tl|rs|rp|"
            + "euros?|euron|avro|евро|євро|dollars?|dólar(?:es)?|dollar[oi]|dolar\\p{L}*|доллар\\p{L}*|долар\\p{L}*|đô la|pounds?|pfund|libras?|sterlin\\p{L}*|"
            + "рубл\\p{L}*|грив\\p{L}*|z[lł]ot\\p{L}*|korun\\p{L}*|liras?|rupees?|rupiah|yen|yuan|đồng)(?!\\p{L})|"
            + "यूरो|डॉलर|डलर|रुप[एयै]|ユーロ|ドル|유로|달러|欧元|美元|يورو|دولار|ريال|درهم|جنيه|\\p{Nd}\\s*(?:円|元|块|원)");
    private static final Pattern DIGIT = Pattern.compile("\\p{Nd}");
    /** What stands in quotes: a message's text, which is no word about the step itself. */
    private static final Pattern QUOTED = Pattern.compile("(?s)[“„][^“”„]*[“”]|«[^«»]*»|\"[^\"]*\"|「[^「」]*」|『[^『』]*』|(?<!\\p{L})['‘][^'‘’]*['’](?!\\p{L})");

    /** Where a message's text begins without quotes, or with one that is never closed. A colon in 10:30 is none. */
    private static final Pattern TEXT = Pattern.compile("(?<!\\p{Nd}):|:(?!\\p{Nd})|：|\\n|[“„«「『\"]");
    private static final Pattern SEND_WORD = (Pattern) KINDS[0][1];
    /** Here what is sent has a message about it. */
    private static final Pattern THAT = words("that|because|for when|so|dass|weil|que|qu['’]|che|dat|że|что|що|rằng|že|bahwa)(?!\\p{L}", "说|說");
    /** "Send 50 to Anna", "Send Anna 50"; not "Send 3 photos", a time or a phone number. */
    private static final Pattern BARE = Pattern.compile("(?iu)^\\p{L}+ (?:\\p{L}+ ){0,2}\\p{Nd}+(?:[.,]\\p{Nd}+)?(?= \\p{L}{1,3}(?!\\p{L})|[^\\p{L}\\p{Nd}:]*$)");
    /** A price without its currency: "Premium for 9.99 a month". */
    private static final Pattern PRICE = Pattern.compile("(?<![\\p{Nd}.,])\\p{Nd}+[.,]\\p{Nd}{2}(?![\\p{Nd}.,]\\p{Nd}|\\p{Nd})");

    static int kinds(String s) {
        if (s == null) return 0;
        s = s.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ").replace('_', ' '); // (an id: "checkoutPayButton")
        int out = 0;
        for (Object[] k : KINDS) if (((Pattern) k[1]).matcher(s).find()) out |= (Integer) k[0];
        return out;
    }

    /** Does it name an amount of money? */
    static boolean amount(String s) {
        return AMOUNT.matcher(s).find() && DIGIT.matcher(s).find();
    }

    private static final Pattern SUBSCRIBES = Pattern.compile("(?i)\\b(?:subscrib(?:e|es|ing)|subscriptions?)\\b");
    private static final Pattern MONEY = Pattern.compile("(?i)\\b(pay|pays|paying|paid|"
            + "payments?|paypal|buy|buys|buying|bought|purchas(e|es|ed|ing)|orders?|ordered|ordering|checkout|check out|"
            + "transfers?|transferring|send money|donat(e|es|ing|ions?)|top up|"
            + "withdraw|withdrawing|withdrawals?|"
            + "bezahl(e|en|t|ung)|zahl(e|en|ung|ungen)|kauf(e|en|t)?|bestell(e|en|t|ung|ungen)|überweis(e|en|t|ung|ungen)|"
            + "payer|payez|paiements?|acheter|achetez|achète|achats?|commander|commandez|virements?|"
            + "pagar|paga|pago|pagos|comprar|compra|compras|compre|pedidos?|transferencias?|"
            + "pagare|pagamento|pagamenti|acquista|acquistare|acquisti|acquisto|ordine|ordini|ordinare|bonifico|"
            + "pague|comprando|encomendas?|transferências?)\\b");

    /** Paying, buying, ordering, a transfer: a card about it is answered on the phone only (WebDevices.money). */
    static boolean money(String s) {
        return s != null && (MONEY.matcher(s).find() || SUBSCRIBES.matcher(s).find() || pays(s));
    }

    /** The same for a button an approval has to cover: subscribing by itself is often free, and is told by its own word. */
    static boolean charges(String s) {
        return s != null && money(SUBSCRIBES.matcher(s).replaceAll(" "));
    }

    /** Does this text speak of paying: a card about it is answered on the phone only (WebDevices.money). In each of Buddy's languages. */
    static boolean pays(String s) {
        return s != null && ((kinds(s) & PAY) != 0 || amount(s));
    }

    /** The confirm's own words, without the text of the message it sends: neither what is quoted nor what follows a colon or stands on lines of its own. */
    static String own(String approved) {
        if (approved == null) return null;
        String out = QUOTED.matcher(approved).replaceAll(" … ");
        java.util.regex.Matcher m = TEXT.matcher(out);
        String step = m.find() ? out.substring(0, m.start()) : out;
        if ((kinds(step) & SEND) != 0 || NOTES.matcher(step).find()) return step + (step.length() < out.length() ? " …" : "");
        return (kinds(out) & SEND) != 0 || NOTES.matcher(out).find() ? out : approved; // (else the quotes hold a button's name: Tap “Delete”)
    }

    /** What the everyday steps go by (sending, calling, the cart): what the text speaks of, but not what comes after a send, which is its message. */
    private static int speaks(String text) {
        final boolean sends = (kinds(text) & SEND) != 0;
        if (sends && (TOLD.matcher(text).find() || starts(SEND_WORD, text))) return SEND;
        int at = first(NOTES, text), sent = Math.min(first(TELLS, text), first(GIVES, text));
        return at < sent ? kinds(text.substring(0, at)) : kinds(text.substring(0, sent)) | (sent < text.length() ? SEND : 0);
    }

    // ------------------------------------------------------------------ the steps that need an approval that leads with them

    private static final String QUOTE = "[“”„«»「」『』\"'‘’]";
    /** "Tap “Buy now”" names that very button. */
    private static final Pattern TAP = Pattern.compile("(?iu)^\\s*(?:(?:tap|press|click|hit|choose|tippe?|drücke?|klicke?|appuye[rz]|touche[rz]?|cliquer?|pulsar?|pulsa|tocar?|toca|点击|点按|点|按|اضغط)(?: (?:on|auf|sur|en|على))?(?: (?:the|den|die|le|el))? ?|(?=\\S[^“”„«»「」『』\"]+\\S\\s*$))"
            + QUOTE + "([^“”„«»「」『』\"]+)" + QUOTE);
    /** What may stand before the step itself: please, I will, shall I, an article; in Chinese also whom or what it is for. */
    private static final Pattern START = Pattern.compile("(?iu)^(?:[^\\p{L}\\p{Nd}]+|(?:please|ok(?:ay)?|yes|now|then|first|i|we|ll|m|will|am|going to|want to|would like to|shall|should|may|can|could|do|you|me to|let me|go ahead and|tap|press|"
            + "bitte|jetzt|dann|ich|wir|du|sie|soll(?:en)?|will(?:st)?|werde|möchte(?:st|n)?|kann(?:st)?|darf|"
            + "je|se|vais|dois|veux|s['’]il (?:te|vous) pla[iî]t|maintenant|por favor|ahora|voy a|quiero|debo|per favore|ora|"
            + "من فضلك|رجاءً?|الآن|هل|أريد(?: أن)?)(?!\\p{L})|j['’]|请|帮我|我?要我?|我想|现在|从 ?|给[^，。发转买订打]{1,8}(?=[发转买订打])|把[^，。]{1,20}(?=(?:删|移除|清空|卸载|取消)[^，。]{0,2}$))");
    /** Where the next step begins. */
    private static final Pattern NEXT = Pattern.compile("(?iu)[.!?;] +|,? (?:and(?: then)?|then|und(?: dann)?|dann|et(?: puis)?|puis|y(?: luego)?|luego|e(?: poi)?|poi|en dan|ve|и|та|और|ثم) |[，；。]?(?:并且?|然后)");
    /** What comes after one of these may be a list's, a question's or somebody else's words. */
    private static final Pattern ABOUT = words("tasks?(?!\\p{L})|to-?dos?(?!\\p{L})|lists?(?!\\p{L})|events?(?!\\p{L})|calendar|notes?(?!\\p{L})|termin|aufgabe|wecker|kalender|liste|einkaufsliste|événement|tâche|agenda|evento|tarea|"
            + "(?:about|how|what|whether|where|which|why|if|wie|was|ob|warum)(?!\\p{L})|comment|cómo|call(?!\\p{L})|phone|ruf|llam|help|hilf|aide|ayud", "清单|待办|日程|记下|如何|怎么|什么|قائمة|حدث|مهمة|كيف");
    /** A step that is not to be done, or the button that says no in a permission dialog. */
    private static final Pattern REFUSES = words("(?:never|not|without|don['’]?t|nicht|nie|ohne|ne|pas|sans|no|sin|non|не)(?!\\p{L})|n['’]|kein|jamais|nunca|não|deny|ablehn|refus|deneg|rifiut|negar|niet|geen|weiger|odmów|запрет|заборон|izin verme|reddet|jangan|tolak|không|đừng|nepovol|zamítn|अनुमति न|मत ",
            "不|别|未|拒绝|(?<!\\p{L})(?:لا|عدم)(?!\\p{L})|رفض|許可しない|拒否|허용 안|거부");
    /** A first word that is a thing or was done already ("Payment reminder", "Gelöschte Fotos"), and the Turkish ones, whose verb comes last. */
    private static final Pattern THING = Pattern.compile("(?iu)(?:\\p{L}+(?:ung|ungs\\p{L}*|ungen|ments?|tions?|ssions?|ci[oó]n(?:es)?|zion[ei]|ção|ções|[ai]d[oa]s?|ed|ée?s?)|(?:(?:ge|be|er|ent)\\p{L}+|\\p{L}+ier)te[nrsm]?|\\p{L}+(?:[её]нн|анн)\\p{L}*|commandes|commande \\p{L}+(?:ée?|er)|pay attention|gelösch\\p{L}*|orders|bookings?|purchases|withdrawals?|access|acc[eè]s|acceso|kasse|caisse|gebot|"
            + "zugriff\\p{L}*|achats?|pagos?|compras|pedidos?|ordin[ei]|toegang|betaling\\p{L}*|bestelling\\p{L}*|zakup\\p{L}*|dostęp\\p{L}*|доступ\\p{L}*|заказ[аы]?|покупк\\p{L}*|pesanan|pembelian|pembayaran|quyền|đơn hàng|objednávk\\p{L}*|platb\\p{L}*|přístup\\p{L}*|"
            + "order (?:history|status|details|summary|confirmation|number|list)|(?:sipariş|satın|öde|sil|kaldır|bağış|havale|yükle|kur|sıfırla|çıkış|[iİ]zin|onayla|kabul|yetki|aç|etkin)\\p{L}*|ال(?!سماح|حصول)\\p{L}+|إذن)(?!\\p{L})|订单|权限|[\\u4e00-\\u9fff]{1,2}(?:的|了的|记录|方式|历史|宝|码)");
    /** Japanese, Korean, Hindi, Nepali: the verb is the last word there, the first one says nothing. */
    private static final Pattern VERB_LAST = Pattern.compile("^(?:[\\u3040-\\u30ff\\uac00-\\ud7a3\\u0900-\\u097f]|[\\u4e00-\\u9fff].*[\\u3040-\\u309f])");
    /** A German or Dutch step that begins with its verb ("Zeige …", "Such mir …"), so the one at its end is part of a name or a list. */
    private static final Pattern VERB_FIRST = Pattern.compile("(?iu)^(?!(?:die|eine|meine|deine|diese|alle|de) )(?:\\p{L}+e (?=\\S+ )|\\p{L}+ (?:mir|mich|dir|uns|den|die|das|der|dem|eine?[nmrs]?|meine?[nmrs]?|alle|de|het|een|mijn) )");
    /** Paying in two words; ButtonWords.BUYS has those on buttons. What is about it ("Send the order confirmation") is no step. */
    private static final Pattern PAYS = Pattern.compile("(?iu)(?:(?:make|place|do) (?:an? |the |my )?(?:payment|purchase|order|reservation|booking|donation|bid|transfer)|(?:die |meine |eine )?(?:" + ButtonWords.BUYS + "))(?! ?\\p{L}{5,})(?!\\p{L})");
    /** These pay only with a number: "Transfer the photos", "Withdraw the permission", "Check out the new café". */
    private static final Pattern MAY_PAY = Pattern.compile("(?iu)(?:transfer|withdraw|check ?out (?!with|now|the cart|my cart|and))\\P{Nd}*$");
    /** "Give WhatsApp access to the microphone". */
    private static final Pattern GRANTS = words("(?:give|gib|gewähr|donne|da(?:le|r)?(?!\\p{L})|dá).*[ ’'](?:access|permission|zugriff|berechtigung|acc[eè]s|acceso|permiso|autorisation)(?!\\p{L})", "(?:给|授予).*权限|(?:منح|امنح)(?!\\p{L})");

    /** The approval's steps, each without what may stand before it: neither what is quoted, what follows a colon, nor a second step after a message, a note or a question. */
    private static List<String> steps(String approved) {
        List<String> out = new ArrayList<>();
        String t = QUOTED.matcher(approved).replaceAll(" … ").trim();
        java.util.regex.Matcher m = TEXT.matcher(t);
        if (m.find()) t = t.substring(0, m.start());
        if (TOLD.matcher(t).find()) return out;
        final int stop = Math.min(aside(t), first(GIVES, t) + 1);
        java.util.regex.Matcher next = NEXT.matcher(t);
        for (int from = 0; from <= t.length() && (from == 0 || from < stop); ) {
            final boolean more = next.find();
            String s = t.substring(from, more ? next.start() : t.length()).trim();
            // ("Rent and Buy" is a name)
            final boolean name = from > 0 && !s.isEmpty() && Character.isUpperCase(s.codePointAt(0)) && ".!?;".indexOf(t.substring(0, from).trim().charAt(t.substring(0, from).trim().length() - 1)) < 0;
            for (java.util.regex.Matcher at = START.matcher(s); at.find() && at.end() > 0; at = START.matcher(s)) s = s.substring(at.end());
            if (!name && !s.isEmpty() && !REFUSES.matcher(s).find()) out.add(s.replaceFirst("[^\\p{L}\\p{M}\\p{Nd}€$£¥]+$", ""));
            if (!more) break;
            from = next.end();
        }
        return out;
    }

    /** Where a message, a note or a question begins. */
    private static int aside(String s) {
        return Math.min(Math.min(first(TELLS, s), first(NOTES, s)), first(ABOUT, s));
    }

    /** The verb at the step's end, where it is what the step does; else null. */
    private static String last(String step) {
        String end = ButtonWords.lastVerb(step);
        if (end == null || VERB_FIRST.matcher(step).find()) return null;
        final String before = step.substring(0, step.length() - end.length());
        final int aside = aside(before);
        if (aside < before.length() && before.trim().indexOf(' ', aside) >= 0) return null; // ("Termin absagen" is one, "Termin Miete zahlen" not)
        return before.matches("(?iu).*(?:^| )(?:zu|zum|om|te|beim|vom) $") ? null : end;
    }

    /** Does the step do this: by its first word, or its last one where the verb stands there? */
    private static boolean leads(String step, Pattern does) {
        if (!VERB_LAST.matcher(step).find() && !THING.matcher(step).lookingAt() && starts(does, step)) return true;
        String end = last(step);
        return end != null && starts(does, end);
    }

    /** The kinds of KINDS a step leads with. */
    private static int leads(String step) {
        int out = starts(GRANTS, step) ? ALLOW : 0;
        for (Object[] k : KINDS) if (leads(step, (Pattern) k[1])) out |= (Integer) k[0];
        if (MAY_PAY.matcher(step).lookingAt()) out &= ~PAY;
        return PAYS.matcher(step).lookingAt() ? out | PAY : out;
    }

    /** What says more than "Delete" or "Log out": all of it, the account, the whole phone. The approval has to say so too. */
    private static final Pattern[] MORE = {
            words("account|konto|compte|cuenta|conta(?!\\p{L})|аккаунт|уч[её]тн|акаунт|обліков|hesap|hesab|खाता|akun|tài khoản|účet|účt|deactivat|deaktiv|désactiv|desactiv|desativ|disattiv|dezaktyw", "账号|账户|帐号|帐户|الحساب|حسابي|アカウント|계정|탈퇴"),
            words("all(?!\\p{L})|alles?(?!\\p{L})|every|entire|whole|data(?!\\p{L})|daten|données|datos|dati(?!\\p{L})|dados|gegevens|dane(?!\\p{L})|данны|дані|veri|tout(?!\\p{L})|tout?e?s(?!\\p{L})|tod[oa]s?(?!\\p{L})|tudo|tutt[ioae]|wszystk|vše|всё|все|всі|усі|tüm|hepsi|semua|tất cả|सभी|सब|empty|leere|vide[rsz]?(?!\\p{L})|vacia",
                    "全部|所有|一切|数据|清空|すべて|全て|データ|모두|모든|전체|데이터|الكل|جميع|كل |بيانات|إفراغ"),
            words("factory|werks|usine|fábrica|fabbrica|fabriek|fabry|заводс|fabrika|pabrik|xuất xưởng|tovární|फ़ैक्ट", "出厂|المصنع|初期化|초기화")};
    private static final Pattern ALWAYS = words("all the time|always|immer|toujours|siempre|sempre|o tempo todo|altijd|zawsze|всегда|в любом|завжди|her zaman|हमेशा|हर समय|selalu|sepanjang waktu|luôn|vždy", "始终|总是|常に|항상|دائم|طوال الوقت|كل الأوقات");

    private static boolean more(Pattern p, String[] says, String step) {
        return p.matcher(String.join("\n", nonNull(says))).find() && !p.matcher(step).find();
    }

    /** Does the step lead with what this button does (want), and name what it is about where the button says more? */
    private static boolean leads(String step, int want, String[] says) {
        if (want == DELETE || want == ACCOUNT) for (Pattern p : MORE) if (more(p, says, step)) return false;
        return (leads(step) & want) != 0;
    }

    private static int first(Pattern p, String s) {
        java.util.regex.Matcher m = p.matcher(s);
        return m.find() ? m.start() : s.length();
    }

    /** Does a step pay? bare: a number without its currency is enough to send money ("Send 50 to Anna"). */
    private static boolean pays(String step, boolean bare) {
        final int does = leads(step);
        if ((does & PAY) != 0 || (does & SUBSCRIBE) != 0 && (amount(step) || PRICE.matcher(step).find())) return true;
        if (aside(step) < step.length() || !starts(GIVES, step) && !step.matches("(?iu).*(?:(?:schick|send|überweis)en|[\\u3040-\\u30ff\\uac00-\\ud7a3\\u0900-\\u097f])")) return false;
        java.util.regex.Matcher that = THAT.matcher(step);
        String sent = that.find() ? step.substring(0, that.start()) : step;
        return first(GIVES, sent) < sent.length() && (amount(sent) || bare && BARE.matcher(sent).find());
    }

    /**
     * Does what the user approved cover this button? says: its label and what else tells what it does (each may be null).
     * send: it only sends a message. place: see above. money: it is in a payment or bank app, or pays by its form.
     */
    static boolean covers(String approved, String[] says, boolean send, int place, boolean money) {
        if (approved == null) return false;
        final String text = own(approved);
        final int have = speaks(text);
        final List<String> steps = steps(approved);
        int does = 0;
        boolean named = false, plain = false, other = false, amount = false;
        for (String s : says) {
            if (s == null || s.trim().isEmpty()) continue;
            does |= kinds(s);
            named |= place == SETTING ? setting(text, s) : names(text, s);
            if (PLAIN.matcher(s).find()) plain = true;
            else other = true;
            amount |= AMOUNT.matcher(s).find();
        }
        if (!plain && !other) return false; // (nothing to go by)
        final int want = Integer.highestOneBit(does);
        if (place == SYSTEM) return false; // (USB debugging, the screen's capture: always the user's, there and then)
        if (place == SETTING && POWER.matcher(String.join("\n", nonNull(says))).find()) return any(steps, s -> power(s, says));
        if (place == SETTING) return named && ((have & SEND) == 0 || any(steps, s -> leads(s, ON) || leads(s, OFF) || (leads(s) & ALLOW) != 0)); // ("Turn on Bold text" sends nothing)
        if (place == INSTALLER || want == INSTALL && (place == STORE_PAGE || INSTALLS.matcher(String.join("\n", nonNull(says))).find()))
            return any(steps, s -> (want == INSTALL || want == 0) && installs(s) || (want == DELETE || want == 0) && uninstalls(s));
        if ((place == PERMISSION || place == VPN) && (want == 0 || want == ALLOW)) return any(steps, s -> allows(s, says, place));
        java.util.regex.Matcher tap = TAP.matcher(approved); // (Tap “Checkout”)
        if (tap.find() && want != 0 && place == ANYWHERE && says[0] != null && squash(tap.group(1)).equals(squash(says[0]))) return true;
        final boolean pays = any(steps, s -> pays(s, money && want == SEND));
        if (money || amount) {
            if (want <= PAY) return pays || want == ALLOW && any(steps, s -> leads(s, ALLOW, says));
        }
        if (send) return (have & SEND) != 0 || named;
        if (want == 0 || want == SEND) return named || plain && !other || want == SEND && (have & SEND) != 0;
        if (want == PAY) return pays;
        if (want == CART || want == SUBSCRIBE) return (have & want) != 0 || pays;
        if (want == ACCOUNT && UNSUBSCRIBES.matcher(text).find()) for (String s : says) if (s != null && s.trim().equalsIgnoreCase("abmelden")) return true;
        return want == CALL || want == BLOCK ? (have & want) != 0 : any(steps, s -> leads(s, want, says));
    }

    private static boolean any(List<String> steps, java.util.function.Predicate<String> does) {
        for (String s : steps) if (does.test(s)) return true;
        return false;
    }

    /** Does it grant an app something, whatever it says of sending ("Allow Signal to send notifications")? */
    static boolean grants(String approved) {
        return any(steps(approved), s -> (leads(s) & ALLOW) != 0 && LEAVE.matcher(s).find());
    }

    private static String[] nonNull(String[] says) {
        String[] out = says.clone();
        for (int i = 0; i < out.length; i++) if (out[i] == null) out[i] = "";
        return out;
    }

    /** "Submit", also with what is handed in, but not an order or a payment. */
    static boolean submits(String[] says) {
        boolean out = false;
        for (String s : says) {
            if (s == null || s.trim().isEmpty()) continue;
            if (!SUBMIT.matcher(s).find() || (kinds(s) & ~SEND) != 0 || AMOUNT.matcher(s).find()) return false;
            out = true;
        }
        return out;
    }

    private static final Pattern SUBMIT = Pattern.compile("(?iu)^[^\\p{L}]*(?:submit(?!\\p{L})|提交)"), UNSUBSCRIBES = words("abbestell|unsubscrib", "取消订阅|退订");

    /** Leave for an app, or the VPN: the step has to say for what, as "Allow" and "Only this time" don't. */
    private static boolean allows(String step, String[] says, int place) {
        final boolean turnsOn = leads(step, ON) && !leads(step, OPENS), leave = LEAVE.matcher(step).find();
        // ("Accept Tom's contact request" is no leave for an app)
        final boolean lets = (leads(step) & ALLOW) != 0 && !leads(step, ACCEPT);
        if (place == VPN) return VPN_WORD.matcher(step).find() && (lets || turnsOn || leads(step, CONNECTS));
        if (REFUSES.matcher(String.join("\n", nonNull(says))).find()) return leave && !lets && !turnsOn;
        if (more(ALWAYS, says, step)) return false;
        return leave && (lets || turnsOn) || lets && LEAVE_MORE.matcher(step).find() && !starts(GRANTS, step) && USES.matcher(step).find();
    }

    private static final Pattern VPN_WORD = Pattern.compile("(?i)vpn|wireguard"), CONNECTS = words("connect|start(?:e|en|er)?(?!\\p{L})|démarr|inici|verbind|connexion|conect|connett|połącz|подключ|підключ|bağlan|hubung|kết nối|připoj", "اتصل|اتصال|接続|연결|连接"),
            USES = words("access|us(?:e|ing)(?!\\p{L})|read|zugriff|zuzugreifen|nutz|verwend|accéder|accès|utilis|acced|acceso|usar", "访问|使用|读取|الوصول|استخدام"),
            // to turn on, but also just to open
            OPENS = words("aç", "打开");

    private static final Pattern INSTALLS = words("(?:re)?install|instal|zainstal|nainstal|установ|встанов|इंस्टॉल|इन्स्टल|स्थापना|pasang|memasang|cài (?!đặt(?! ứng))|yükle|kur(?!\\p{L})", "تثبيت|ثبّ?ت|(?<!アン)インストール|설치|安装"),
            APP = words("(?:the |my |this |die |diese |l['’]|la |el )?(?:(?!(?:of|from|in|for|on|to|von|vom|aus|im|für|des?|du|dans|del|para|van)(?!\\p{L}))\\S+[ -]){0,3}?(?:apps?|application|anwendung|applicazion[ei]|aplicaci[oó]n|aplicativo|aplikac\\p{L}*|aplikas\\p{L}*|приложени\\p{L}*|застосун\\p{L}*|додат\\p{L}*|uygulama\\p{L}*|ứng dụng)"
                    + "(?: (?:from|on|in|aus|im|von|vom|auf|depuis|de|desde) .*| ?" + NAME + "|[^\\p{L}]*$)", "(?:[^，。的]{0,12}(?:应用|软件)|تطبيق)[^\\p{L}]*(?:\\p{Lu}[\\p{L}\\p{Nd} ]*)?$"),
            // (its words are also for setting an alarm)
            CLOCK = words("alarm|timer|wecker|будильник|таймер|напомин|нагадув|hatırlat|báo thức|hẹn giờ|budík|pengatur waktu", "منبه|アラーム|알람|闹钟"),
            // one capitalised word may be a photo's name in German, and clearing or cancelling something isn't about an app
            NO_NAME = words("lösch|entfern|aktualis|lad|clear|cancel|unsub|unf|empt|discard|eras|wipe|trash|annul|vide|vaci|borr|anul|отмен|iptal|hủy|batal|zruš", "取消|清|إلغاء|مسح"),
            NAMED = Pattern.compile(NAME),
            UNINSTALLS = words("un-?install|d[eé]s?ïn?install|d[ée]s?-?install|desinstal|disinstall|odinstal|удал\\p{L}* прил|деинстал|видал\\p{L}* заст|kaldır|अनइंस्टॉल|gỡ cài|copot", "إلغاء تثبيت|إزالة تثبيت|アンインストール|제거|卸载");

    /** Installs an app: updating or downloading may as well be about a list or an invoice. */
    private static boolean installs(String step) {
        if ((leads(step) & INSTALL) == 0 || CLOCK.matcher(step).find()) return false;
        return leads(step, INSTALLS) || starts(SETS_UP, step) || STORE_NAME.matcher(step).find() || app(step);
    }

    private static final Pattern STORE_NAME = Pattern.compile("(?i)" + STORE), SETS_UP = words(SET_UP, "$^");

    private static boolean uninstalls(String step) {
        return leads(step, UNINSTALLS) || (leads(step) & DELETE) != 0 && app(step);
    }

    /** Is it done to an app ("Delete the Signal app", "Signal-App löschen", "Remove Signal"), and not to its cache or its icon? */
    private static boolean app(String step) {
        String end = last(step), what = end == null ? step.replaceFirst("^(?:[\\u4e00-\\u9fff]{2}|[^ ]+) ?", "") : step.substring(0, step.length() - end.length()).trim();
        return starts(APP, what) || end == null && !starts(NO_NAME, step) && NAMED.matcher(what).lookingAt();
    }

    /** Does the text name this button: its whole label, or at least half of the words that tell it from others? */
    private static boolean names(String text, String label) {
        final String l = squash(label), t = squash(text);
        if (l.isEmpty() || l.matches("on|off|ok|yes|no")) return false;
        if (ApprovalOrder.covers(text, false, true, label)) return true;
        if (l.length() >= 4 && t.contains(l)) return true;
        int words = 0, said = 0;
        for (String w : label.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{Nd}]+")) {
            if (w.length() < 3 || kinds(w) != 0) continue;
            words++;
            if (ApprovalOrder.covers(text, false, true, w)) said++;
        }
        return words > 0 && said * 2 >= words;
    }

    // ------------------------------------------------------------------ the switches in Settings

    /** Words in a setting's name that don't tell it from another: "Dark theme" is dark mode. */
    private static final Pattern FILLER = Pattern.compile("(?iu)(?<!\\p{L})(?:mode|modus|theme|thema|design|thème|tema|modo|motyw|tryb|тема|режим|screen|the|all|alle|allow|zulassen|erlauben)(?!\\p{L})|模式|主题|所有|全部|允许|モード|テーマ|모드|테마");
    /** One that gives more away, so the step has to turn on or off that very one (power). */
    private static final Pattern POWER = words("debug|отлад|налагод|hata ayıkla|depura|débog|ladění|gỡ lỗi|डीबग|tether|admin|админ|адмін|yönetici|unknown|unbekannt|inconnu|desconocid|desconhecid|sconosciut|onbekend|nieznan|неизвестн|невідом|bilinmeyen|tidak dikenal|không xác định|neznám|अज्ञात|"
            + "hotspot|root|oem|unlock|entsperr|develop|entwickl|développ|desarroll|desenvolv|sviluppat|ontwikkel|programist|разработ|розробн|geliştirici|pengembang|nhà phát triển|vývojář|डेवलपर|accessib|bedienungshilf|scan|calling|remote|assistant|play protect|"
            + "(?:screen|auto)[ -]?lock|lock ?screen|(?:bildschirm|display)sperre|sperrbildschirm|verrouillage|bloqueo|blocco|bloqueio|блокир|блокув|zámek|blokad", "来源|开发|锁屏|屏幕锁|المطور|تصحيح|مصادر غير|قفل|画面ロック|開発|잠금|개발자|알 수 없는|调试|调適|热点|未知|管理员|共享|デバッグ|テザリング|提供元不明|디버깅|테더링");
    private static final Pattern IN = Pattern.compile("(?iu)(?:^|.*[^\\p{L}])(?:in|for|from|within|inside|für|bei|von|dans|pour|en|para|per|voor|van|dla|w|в|для|для|için|di|untuk|trong|cho|ve?|pro) $");
    /** After a setting's name: still the same setting. */
    private static final Pattern STAYS = Pattern.compile("(?iu)^(?:\\p{L}{1,3}(?!\\p{L})|(?:again|please|now|until|when|while|with|from|jetzt|bitte|wieder|setting|switch)(?!\\p{L})|[\\u3041-\\u309f的给和并])");
    /** Going somewhere before or after the switch: "Open Chrome and turn on dark mode". */
    private static final String GOES = "(?:open|go to|launch|öffne|gehe? (?:zu|in)|ouvr|va dans|abr[aei]|apri|ve a|otwórz|открой|відкрий|buka|mở|otevř)";
    private static final Pattern GOES_FIRST = Pattern.compile("(?iu)^\\s*" + GOES + "[^,;]*?(?:[,;]| and| und| et| y| e| i| и| та| dan| và| a| then| to)+ (?=\\p{L})"),
            GOES_AFTER = Pattern.compile("(?iu)(?:[,;]| and| und| et| y| e| i| и| та| dan| và| a| then)+ " + GOES + ".*$"),
            GOES_ZH = Pattern.compile("^\\s*打开[^，。并]*(?:，|。|并|然后|，然后)(?=.*(?:打开|开启|启用|关闭|关掉|停用|禁用))");

    /** Names this setting, the same in both: Wi-Fi is WLAN. */
    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("wi[-\u2010\u2011 ]?fi|wlan|无线局域网", "wifi")
                .replaceAll("akkus? ?spar\\p{L}*|energiespar\\p{L}*|stromspar\\p{L}*|(?:battery|power) sav(?:er|ing)", "batterysaver")
                .replaceAll("[-\u2010\u2011]", " ").replaceAll("dunkelmodus|dunkle[nrs]? (?:modus|design)|dark (?:mode|theme)", "darkmode").replaceAll("mobilen daten", "mobile daten").replaceAll("(?:wifi|mobiler?|portable) hotspot", "hotspot").replaceAll("[“”\"„«»「」]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Does the text name this setting, and not one beside it ("USB tethering" is no "USB debugging", "Wi-Fi scanning" no "Wi-Fi")? */
    private static boolean setting(String text, String label) {
        String t = GOES_ZH.matcher(GOES_AFTER.matcher(GOES_FIRST.matcher(text).replaceFirst("")).replaceFirst("")).replaceFirst("");
        t = plain(t);
        final boolean leave = LEAVE.matcher(t).find();
        final String whole = plain(USE.matcher(label).replaceAll(" ")), l = plain(FILLER.matcher(whole).replaceAll(" "));
        if (whole.isEmpty() || whole.matches("on|off|ok|yes|no")) return false;
        if (l.isEmpty() || (kinds(l) & ALLOW) != 0 && l.indexOf(' ') < 0 && l.length() < 12) return false; // (a bare "Allow" doesn't say what)
        for (String name : l.equals(whole) ? new String[]{whole} : new String[]{whole, l}) if (stands(t, name, leave, false)) return true;
        int words = 0, said = 0;
        for (String w : l.split("[^\\p{L}\\p{M}\\p{Nd}]+")) {
            if (w.length() < (Character.isIdeographic(w.isEmpty() ? 'a' : w.codePointAt(0)) ? 2 : 3)) continue;
            words++;
            if (ApprovalOrder.covers(t, false, true, w)) said++;
            else if (kinds(w) != 0) return false;
        }
        return words > 1 && said * 2 > words;
    }

    /** The powerful ones: turned on or off in so many words, not opened, looked for or a setting beside them. */
    private static boolean power(String step, String[] says) {
        if (LEAVE.matcher(step).find() || !(leads(step, ON) && !leads(step, OPENS) || leads(step, OFF) || (leads(step) & ALLOW) != 0)) return false;
        for (String s : nonNull(says)) {
            String name = plain(USE.matcher(s).replaceAll(" "));
            if (POWER.matcher(name).find() && stands(plain(step), name, false, true)) return true;
        }
        return false;
    }

    private static boolean stands(String t, String name, boolean leave, boolean only) {
        for (int at = t.indexOf(name); at >= 0; at = t.indexOf(name, at + 1)) {
            final int end = at + name.length();
            final String before = t.substring(0, at), after = t.substring(end);
            final boolean spaced = !Character.isIdeographic(name.codePointAt(0));
            if (spaced && at > 0 && Character.isLetterOrDigit(t.charAt(at - 1)) && t.charAt(at - 1) < 0x2e80 && !before.endsWith("ال")) continue;
            if (!leave && IN.matcher(before).matches()) continue;
            final String next = after.trim();
            if (next.isEmpty() || !Character.isLetterOrDigit(next.codePointAt(0)) || STAYS.matcher(next).find()) return true;
            if (after.charAt(0) != ' ' && next.codePointAt(0) < 0x2e80) continue; // (inside a longer word)
            if (starts(ON, next) || starts(OFF, next) || !only && (starts(LEAVE, next) || starts(FILLER, next))) return true;
        }
        return false;
    }

    private static boolean starts(Pattern p, String s) {
        return p.matcher(s).lookingAt();
    }

    private static String squash(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{Nd}]+", "");
    }
}
