package app.buddy.assistant;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Is a text field clearly for a password, a PIN, a one-time code or card details, also when the app didn't mark it as a
 * password? Those are the user's to type, on the phone and in the background browser. It goes by the one field alone,
 * and only by what names such a thing whole: "code" by itself can be a postcode, a promo code or a class's code, and a
 * "PIN code" is a postcode in India, so neither says enough.
 * Plain Java that names no other class of Buddy, so tools/secret-field-test.sh runs it on a computer.
 */
final class SecretField {
    private SecretField() {
    }

    static final String PASSWORD = "password", CODE = "one-time code", CARD = "payment";

    // Every text is looked at in lower case, with one space for each run of signs, "_" and so on (see words).

    private static final String NOT_LETTER = "(?<![\\p{L}\\p{M}])", END = "(?![\\p{L}\\p{M}])";

    /** Whole words, or whole parts of a text in the languages without spaces. */
    private static Pattern any(String... words) {
        return Pattern.compile(NOT_LETTER + "(?:" + String.join("|", words) + ")" + END);
    }

    private static final Pattern PASSWORDS = any(
            "passwords?(?! (?:hint|length|manager))", "passwd", "pwd", "pass ?phrase", "pass ?codes?",
            "mot de passe", "contraseña", "senha", "palavra passe", "\\p{L}*passwort", "kennwort", "geheimzahl", "wachtwoord",
            "hasło", "пароль", "şifre(?:niz|n|si|nizi|yi)?",
            "(?:yeni|eski|mevcut) parola", "parola(?:nız|nızı|nı|sı)", "parola(?:yı)? (?:girin|giriniz|gir)", // ("parola" alone is any word in Italian)
            "kata sandi", "mật khẩu", "heslo",
            "पासवर्ड", "पासकोड", "كلمة (?:المرور|السر)", "الرقم السري", "رمز المرور", "الرمز السري");
    /** The languages without spaces: anywhere in the text. */
    private static final Pattern PASSWORDS_CJK = Pattern.compile("密码|密碼|口令|暗証番号|パスワード|パスコード|비밀 ?번호|패스워드");

    private static final Pattern CODES = any(
            "otps?(?! bank)", "totp", "one time (?:code|pass ?code|password|pin)", "2 ?fa", "(?:two|2) (?:factor|step) (?:auth\\p{L}*|verification|code|pin)",
            "(?:verification|verify|authentication|authenticator|auth|security|sms|otp|log ?in|sign ?in|recovery|backup) ?codes?",
            "(?:confirmation|confirm) ?code",
            "(?:verif|verification|verify|auth|sms|otp|login)code",
            "code (?:we |that was |was )?(?:just )?(?:sent|texted|emailed) (?:to|by|via|you)", "code we(?: ve)? (?:just )?(?:sent|texted|emailed)",
            "code (?:from|in) (?:the |your |an? )?(?:sms|text|text message|authenticator|authenticator app|email|e mail)",
            // French, Spanish, Portuguese, Italian
            "code (?:de |d )?(?:vérification|confirmation|sécurité|authentification|validation|connexion)", "code (?:à )?usage unique",
            "code (?:reçu |envoyé )?par (?:sms|e mail|texto)", "code (?:sms|secret|confidentiel)",
            "código (?:de )?(?:verificación|confirmación|seguridad|autenticación|un solo uso|sms)", "clave (?:dinámica|de un solo uso)",
            "código (?:de )?(?:verificação|confirmação|segurança|autenticação|uso único)", "código (?:enviado|recibido|recebido) por (?:sms|correo|e mail)",
            "codice (?:di )?(?:verifica|conferma|sicurezza|autenticazione|monouso|sms)", "codice (?:ricevuto|inviato) (?:via|per) sms",
            // German, Dutch, Polish, Czech
            "(?:bestätigungs|verifizierungs|sicherheits|einmal|anmelde|authentifizierungs|sms|prüf) ?codes?", "(?:sms|m|push|mobile|chip|photo) ?tan",
            "tan (?:eingeben|nummer)",
            "(?:verificatie|bevestigings|beveiligings|inlog|sms|eenmalige) ?code",
            "kod (?:weryfikacyjny|potwierdzający|bezpieczeństwa|autoryzacyjny|uwierzytelniający|jednorazowy|sms|z sms a?)",
            "(?:ověřovací|potvrzovací|bezpečnostní|jednorázový|autorizační|sms) kód", "kód ze? sms",
            // Russian, Ukrainian, Turkish, Hindi, Nepali, Indonesian, Vietnamese, Arabic
            "код (?:подтверждения|проверки|безопасности|авторизации|из (?:смс|sms|сообщения|письма))", "(?:смс|sms|одноразовый) ?код",
            "код (?:підтвердження|перевірки|безпеки|авторизації|з (?:смс|sms|повідомлення))",
            "(?:doğrulama|onay|güvenlik|sms|tek kullanımlık|giriş) kodu(?:nu|nuz|nuzu)?",
            "ओटीपी", "(?:सत्यापन|प्रमाणीकरण|सुरक्षा|पुष्टिकरण|वन टाइम) कोड",
            "kode (?:verifikasi|konfirmasi|keamanan|otentikasi|sms|sekali pakai)", "mã (?:xác (?:minh|nhận|thực)|bảo mật|sms)",
            "(?:رمز|كود) (?:التحقق|التأكيد|الأمان|المصادقة|لمرة واحدة)");
    private static final Pattern CODES_CJK = Pattern.compile("验证码|驗證碼|驗証碼|校验码|校驗碼|动态码|動態碼|安全码|安全碼|(?<!订单|訂單|预订|預訂)(?:确认码|確認碼)|"
            + "認証コード|認証番号|(?<!予約|注文)(?:確認コード|確認番号)|検証コード|セキュリティ ?コード|ワンタイム|인증 ?(?:번호|코드)|보안 ?코드|확인 ?코드|일회용 ?(?:번호|코드)");
    /** "6-digit code", but not one that says it is something else. */
    private static final Pattern DIGITS = any("(?:[4-8]|four|five|six|seven|eight) digits? code");

    /** What is printed on a card beside its number. */
    private static final Pattern CARD_REST = any(
            "cvv", "cvc", "csc", "cvn", "cvccode", "cvvcode", "card (?:security|verification) (?:code|number|value)",
            "cc ?(?:exp|expiry|csc)", "valid thru", "cryptogramme(?: visuel)?",
            "(?:karten)?prüf(?:nummer|ziffer)", "सीवीवी");
    /** A card's expiry, but not the end of a whole date (DD/MM/YY), nor the month something began. */
    private static final Pattern EXPIRY = Pattern.compile("(?<!(?:dd|jj|tt|gg|дд) )" + NOT_LETTER + "(?:mm (?:yy|aa|jj|rr)|мм гг)" + END);
    private static final Pattern BEGAN = any("start\\p{L}*", "began", "begin", "from", "since", "birth", "issued?");
    private static final Pattern CARDS = any(
            "(?:credit |debit |bank |payment )?card ?(?:number|num|no|nr)", "(?:credit|debit) ?card(?:number|num|no)",
            "cc ?(?:number|num|no|name)", "card (?:exp|expiry|expires|expiration|valid)(?: \\p{L}+)?",
            "expir\\p{L}* (?:date |month |year )?(?:of |on )?(?:the |your )?(?:credit |debit |bank )?card",
            "name (?:as )?on (?:the |your )?(?:credit |debit |bank )?card", "card ?holder(?: s)? name",
            "numéro de (?:la |votre |ta )?carte(?: bancaire| bleue| de crédit)?",
            "número de (?:la |tu |su )?tarjeta", "número do (?:seu )?cartão", "numero (?:della |di )?(?:tua )?carta",
            "(?:kredit|giro|bank|debit)? ?kartennummer", "(?:credit|bank|debit)? ?kaartnummer",
            "numer karty", "číslo (?:platební |kreditní )?karty", "номер (?:банковской |вашей )?карты", "номер (?:банківської |вашої )?картки",
            "kart (?:numarası|numaranız|no)", "nomor kartu", "số thẻ", "कार्ड (?:नंबर|नम्बर|संख्या)",
            "رقم (?:البطاقة|بطاقتك|بطاقة الائتمان)");
    private static final Pattern CARDS_CJK = Pattern.compile("(?:银行|銀行|信用|借记|储蓄)卡(?:卡)?[号號]|^(?:请输入)?卡[号號]$|カード ?番号|카드 ?번호");

    /** A booking has a "confirmation code" too; and the codes and cards that are no secret and that nobody pays with. */
    private static final Pattern CONFIRMATION = any("(?:confirm|conferma|bestätig|bevestig)\\p{L}*");
    private static final Pattern BOOKING = any("booking", "reservation", "flight", "ticket", "order", "pnr", "itinerary", "trip", "check in");
    private static final Pattern OTHER_CODE = any("post", "postal", "zip", "area", "country", "promo", "discount", "coupon", "voucher", "gift",
            "invite", "invitation", "referral", "class", "game", "room", "join", "group", "product");
    private static final Pattern OTHER_CARD = Pattern.compile("loyalty|librar|pan card|aadha|voter|metro|travel|trading|player|report card|fuel|member|reward|club|gift|insur|health|student|business card|identity|id card|sim card|"
            + "transit|bonus|points|fidélité|vitale|identité|cadeau|fidelidad|regalo|socio|identidad|fidelidade|presente|fedeltà|identità|regalo|kunden|treue|geschenk|klanten|"
            + "podarunk|lojaln|biblioteczn|věrnost|dárk|klubov|скид|бонус|подар|лояльн|знижк|подарунк|hediye|sadakat|kimlik|üye|anggota|thành viên|quà tặng|"
            + "ポイント|会員|會員|会员|礼品|ギフト|회원|멤버십|기프트|포인트|सदस्य");

    /** A label that is all about a PIN: "PIN", "Enter your 4-digit PIN", "Code PIN", the ids et_pin and pinEntry. */
    private static final Pattern PIN = Pattern.compile("(?:(?:\\p{N}+|digits?|please|enter|type|input|your|my|a|the|new|old|current|confirm|re|retype|repeat|set|create|"
            + "choose|personal|secret|security|numeric|card|atm|debit|credit|sim|bank|banking|upi|mobile|transaction|payment|wallet|app|account|login|"
            + "unlock|lock|screen|user|et|edt|edit|txt|text|field|box|"
            + "code|saisir|saisissez|entrez|votre|ton|nouveau|código|introduce|introduzca|ingresa|ingrese|tu|su|digite|insira|seu|o|el|codice|inserisci|il|tuo|"
            + "geben|gib|sie|ihre|ihren|deine|deinen|die|den|neue|neuen|voer|je|uw|jouw|nieuwe|kod|wpisz|podaj|swój|nowy|kód|zadejte|svůj|nový|"
            + "введите|введіть|ваш|yeni|kode|masukkan|baru|mã|nhập|अपना|अपनी|कृपया|नया|यूपीआई|एटीएम|आफ्नो|رمز|أدخل|请 ?输入|输入|請輸入|輸入) )*"
            + "(?:pin|m ?pin|t ?pin|pin ?code (?:eingeben|invoeren|in)|пин|пін|(?:пин|пін|pin) ?код|पिन)"
            + "(?: (?:\\p{N}+|number|numbers|entry|input|field|box|edit|text|view|et|here|again|digits?|eingeben|ein|bestätigen|wiederholen|invoeren|in|"
            + "numarası|girin|kodu|anda|của|bạn|दर्ज करें|डालें|नंबर|हाल्नुहोस्|码|碼|コード|を入力|を入力してください|번호|입력|번호 입력))*");
    /** A PIN code that says what it opens, so no postcode. */
    private static final Pattern PIN_CODE = any("(?:sim|atm|card|security|secret|login|unlock|bank|upi|wallet|transaction|account) pin ?code");

    /** On a map or a board a pin is made and named: without a number's keyboard or the capitals of "PIN" these may be that. */
    private static final Pattern PLACED = Pattern.compile("(?:create|new|edit|my|your|choose|set)(?: (?:a|the|your|new))* pin");

    /** Who the user is, where they are sent a new password or a code: that is no secret itself. */
    private static final Pattern ACCOUNT = any("e ?mail", "mail", "user ?name", "phone", "mobile (?:number|no)", "e posta", "correo", "почта", "пошта");
    private static final Pattern RESET = any("reset\\p{L}*", "forg[eo]t\\p{L}*", "recover\\p{L}*", "réinitialis\\p{L}*", "oublié", "restablec\\p{L}*",
            "recuper\\p{L}*", "olvid\\p{L}*", "redefin\\p{L}*", "reimposta\\p{L}*", "zurück\\p{L}*", "zurueck\\p{L}*", "vergessen", "herstellen", "vergeten",
            "zresetować", "сброс\\p{L}*", "восстанов\\p{L}*", "скинути", "відновити", "sıfırla\\p{L}*");
    private static final Pattern NUMBER_ASKED = any("(?:phone|mobile|cell) (?:number|no)", "e ?mail address");
    private static final Pattern TO_GET = any("receive", "get", "send", "ll send");

    /** A field that looks something up, whatever for. */
    private static final Pattern SEARCH = Pattern.compile("^(?:(?:search|find|filter|suche|suchen|recherche|rechercher|buscar|pesquisar|cerca|zoeken|"
            + "szukaj|hledat|поиск|найти|пошук|ara|telusuri|cari|tìm kiếm|खोजें|بحث)" + END + "|検索|搜索|搜尋|검색)|(?:検索|搜索|搜尋|검색)$");
    private static final Pattern SEARCH_ID = any("search\\p{L}*", "query", "filter");

    /** What a number field can be for although its app asked for the keyboard of a PIN, which has only digits. */
    private static final Pattern NUMBER = any("amount", "sum", "total", "price", "cost", "quantity", "qty", "phone", "mobile", "tel", "telephone", "zip",
            "post ?code", "postal", "pin ?code", "age", "weight", "height", "date", "year", "month", "day", "hours?", "minutes?", "seconds?",
            "score", "count", "limit", "percent", "page", "betrag", "menge", "montant", "importe", "cantidad", "importo", "valor", "bedrag", "kwota", "сумма",
            "сума", "tutar", "jumlah", "số tiền", "částka", "المبلغ", "राशि", "金额", "金額", "금액");

    /** What an app or a page says of the field for filling it in by itself: Android's hints and the web's autocomplete. */
    private static final Pattern FILL_PASSWORD = Pattern.compile("(?i)password"), FILL_CODE = Pattern.compile("(?i)otp|one-time-code"),
            FILL_CARD = Pattern.compile("(?i)creditCard|(?:^|\\s)cc-(?!type)");

    /** Of a label or an id, no more than this is looked at: a page can write any length. */
    private static final int LONGEST = 200;

    private static final int CLASS = 0xf, VARIATION = 0xff0, TEXT = 1, DIGIT = 2; // (android.text.InputType)

    /**
     * What a text field is for: PASSWORD (a PIN too), CODE or CARD, or null when nothing clearly says one of them.
     * password: its app marks it as one. inputType: Android's, 0 when not known; a visible password's says nothing,
     * as many plain fields have it to keep the keyboard's suggestions out. sensitive: Android's mark for what only
     * accessibility tools may see. multiLine: a message, a note or an editor, whose words say what it is about, not what
     * goes in. autofill, ids (a page has a name too) and labels (hint, description, label): as the app or the page has
     * them, or null.
     */
    static String kind(boolean password, int inputType, boolean sensitive, boolean multiLine, String autofill, String[] ids, String... labels) {
        if (password || sensitive) return PASSWORD;
        if (autofill != null) {
            if (FILL_CODE.matcher(autofill).find()) return CODE;
            if (FILL_CARD.matcher(autofill).find()) return CARD;
            if (FILL_PASSWORD.matcher(autofill).find()) return PASSWORD;
        }
        final int kind = inputType & CLASS, variation = inputType & VARIATION;
        if (kind == TEXT && (variation == 0x80 || variation == 0xe0)) return PASSWORD;
        final String[] says = new String[ids.length + labels.length];
        for (int i = 0; i < ids.length; i++) { // com.shop:id/etPinCode1: et pin code 1
            says[i] = ids[i] == null ? "" : words(ids[i].substring(ids[i].indexOf('/') + 1)
                    .replaceAll("(?<=[\\p{Ll}\\d])(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})|(?<=\\p{L})(?=\\d)", " "));
        }
        for (int i = 0; i < labels.length; i++) says[ids.length + i] = labels[i] == null ? "" : words(labels[i]);
        final String all = String.join(" | ", says);
        if (kind == DIGIT && variation == 0x10 && !NUMBER.matcher(all).find()) return PASSWORD;
        if (multiLine) return null;
        for (int i = 0; i < says.length; i++) if ((i < ids.length ? SEARCH_ID : SEARCH).matcher(says[i]).find()) return null;
        for (int i = 0; i < says.length; i++) {
            final String s = says[i];
            if (s.isEmpty()) continue;
            if (CARD_REST.matcher(s).find() || EXPIRY.matcher(s).find() && !BEGAN.matcher(all).find()) return CARD;
            if (CARDS.matcher(s).find() || CARDS_CJK.matcher(s).find()) {
                if (!OTHER_CARD.matcher(all).find()) return CARD;
                continue;
            }
            if (CODES.matcher(s).find() || CODES_CJK.matcher(s).find()) {
                if (NUMBER_ASKED.matcher(s).find() && (i < ids.length || TO_GET.matcher(s).find())) continue; // (where it is sent)
                if (!CONFIRMATION.matcher(s).find() || !BOOKING.matcher(all).find()) return CODE;
                continue;
            }
            if (DIGITS.matcher(s).find() && !OTHER_CODE.matcher(all).find()) return CODE;
            if (PASSWORDS.matcher(s).find() || PASSWORDS_CJK.matcher(s).find()) {
                if (!RESET.matcher(s).find() || !ACCOUNT.matcher(all).find()) return PASSWORD;
                continue;
            }
            if (PIN_CODE.matcher(s).find()) return PASSWORD;
            if (!PIN.matcher(s).matches()) continue;
            final boolean placed = i < ids.length ? ids[i].contains("pinterest")
                    : ids.length > 0 && ids[0] != null && ids[0].contains("pinterest")
                    || kind != DIGIT && PLACED.matcher(s).matches() && !labels[i - ids.length].contains("PIN");
            if (!placed) return PASSWORD;
        }
        return null;
    }

    /** The words of a text or an id, in lower case with one space between them; a Latin word in a Chinese text is one too. */
    private static String words(String s) {
        if (s.length() > LONGEST) s = s.substring(0, LONGEST);
        return Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace("i\u0307", "i").replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ")
                .replaceAll("(?<=[a-z0-9])(?=[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7a3])|(?<=[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7a3])(?=[a-z0-9])", " ")
                .trim();
    }
}
