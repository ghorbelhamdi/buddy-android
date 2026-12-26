package app.buddy.assistant;

/**
 * SecretField on a computer, run by tools/secret-field-test.sh: the fields that are the user's to fill in, and those that
 * only sound like one, which an agent has to go on typing in.
 */
public final class SecretFieldTest {
    static int n, failed;

    /** {id, hint}: "" for none. */
    private static final String[][] PASSWORD = {
            {"", "Password"}, {"", "Enter your PIN"}, {"", "PIN"}, {"", "4-digit PIN"}, {"", "New PIN"}, {"", "Card PIN"}, {"", "UPI PIN"}, {"", "SIM PIN code"},
            {"com.bank:id/et_pin", ""}, {"com.bank:id/pinEntry", ""}, {"com.bank:id/pin_1", ""}, {"com.bank:id/mpin", ""}, {"com.bank:id/editTextPin", ""},
            {"", "Passcode"}, {"", "Mot de passe"}, {"", "Code PIN"}, {"", "Saisissez votre code PIN"}, {"", "Contraseña"}, {"", "PIN eingeben"},
            {"", "Passwort"}, {"", "Wachtwoord"}, {"", "Voer je pincode in"}, {"", "Kod PIN"}, {"", "Пароль"}, {"", "ПИН-код"}, {"", "Şifreniz"},
            {"", "पासवर्ड"}, {"", "पिन दर्ज करें"}, {"", "Kata sandi"}, {"", "Mật khẩu"}, {"", "Mã PIN"}, {"", "Heslo"}, {"", "كلمة المرور"},
            {"", "暗証番号"}, {"", "パスワード"}, {"com.app:id/PINView", ""}, {"", "Yeni parola"}, {"", "ŞİFRE"}, {"", "Create your PIN"}, {"", "Email password"},
            {"", "Reset password"}, {"com.app:id/reset_password", "New password"}, {"", "Enter the password sent to your email"}, {"", "비밀번호"}, {"", "请输入密码"}, {"", "请输入PIN码"},
    };
    private static final String[][] CODE = {
            {"", "Verification code"}, {"", "Enter the 6-digit code"}, {"", "Security code"}, {"", "Confirmation code"}, {"", "OTP"}, {"", "One-time password"},
            {"", "Enter the code we sent to +1 555 0100"}, {"", "Code from SMS"}, {"", "2FA code"}, {"", "Two-factor code"}, {"com.app:id/OTPEditText", ""}, {"", "Email verification code"}, {"", "Enter OTP sent to your mobile number"}, {"com.app:id/otp_1", ""}, {"com.app:id/etOtp", ""}, {"com.app:id/ticket_code", "OTP"},
            {"com.app:id/verification_code_input", ""}, {"com.app:id/smsCode", ""}, {"com.app:id/verifycode", "Code"}, {"com.app:id/code", "Code sent to you"},
            {"", "Code de vérification"}, {"", "Code reçu par SMS"}, {"", "Code d’authentification"}, {"", "Código de verificación"}, {"", "Código de verificação"},
            {"", "Codice di verifica"}, {"", "Bestätigungscode"}, {"", "SMS-Code"}, {"", "SMS-TAN"}, {"", "Verificatiecode"}, {"", "Kod weryfikacyjny"},
            {"", "Код подтверждения"}, {"", "Код з SMS"}, {"", "Doğrulama kodu"}, {"", "सत्यापन कोड"}, {"", "ओटीपी"}, {"", "Kode verifikasi"}, {"", "Mã xác minh"},
            {"", "Ověřovací kód"}, {"", "رمز التحقق"}, {"", "认证码 验证码"}, {"", "請輸入驗證碼"}, {"", "確認コード"}, {"", "인증번호 입력"},
    };
    private static final String[][] CARD = {
            {"", "Card number"}, {"", "Credit card number"}, {"", "CVV"}, {"", "CVC2"}, {"", "MM/YY"}, {"", "Expiry (MM/YY)"}, {"com.shop:id/CVVEditText", ""}, {"", "Name on card"}, {"", "Card expiry date"}, {"", "Valid thru"},
            {"com.shop:id/cardNumber", ""}, {"com.shop:id/card_number_edit", ""}, {"com.shop:id/cvv2", ""}, {"com.shop:id/member_cvv", ""}, {"", "Prüfnummer"}, {"cc-number", ""}, {"", "Numéro de carte"},
            {"", "Cryptogramme visuel"}, {"", "Número de tarjeta"}, {"", "Número do cartão"}, {"", "Numero della carta"}, {"", "Kartennummer"}, {"", "Kaartnummer"},
            {"", "Numer karty"}, {"", "Номер карты"}, {"", "Kart numarası"}, {"", "Nomor kartu"}, {"", "कार्ड नंबर"}, {"", "Číslo karty"}, {"", "رقم البطاقة"},
            {"", "银行卡号"}, {"", "カード番号"}, {"", "카드 번호"},
    };
    private static final String[][] OPEN = {
            {"", ""}, {"", "Message"}, {"", "Code"}, {"com.app:id/code", ""}, {"", "Enter code"},
            // codes that are no secret
            {"", "Postcode"}, {"", "Post code"}, {"", "Postal code"}, {"", "ZIP code"}, {"", "6-digit postal code"}, {"", "Pincode"}, {"", "Enter delivery PIN code"},
            {"com.shop:id/pincode", "Pincode"}, {"com.shop:id/pin_code", "Area PIN code"}, {"", "पिन कोड"}, {"", "Promo code"}, {"", "Discount code"},
            {"", "Coupon or voucher code"}, {"", "Gift code"}, {"", "Referral code"}, {"", "Country code"}, {"", "Area code"}, {"", "Dial code"},
            {"", "QR code"}, {"", "QR code content"}, {"", "Barcode"}, {"", "Product code"}, {"", "Class code"}, {"", "Room code"}, {"", "6-digit class code"},
            {"", "SWIFT code"}, {"", "Color code"}, {"", "Booking confirmation code"}, {"com.air:id/booking", "Confirmation code"}, {"", "Tracking code"},
            {"", "Code postal"}, {"", "Code promo"}, {"", "Code pays"}, {"", "Código postal"}, {"", "Código de descuento"}, {"", "Código promocional"},
            {"", "CEP"}, {"", "Codice postale"}, {"", "Codice sconto"}, {"", "Codice fiscale"}, {"", "Postleitzahl"}, {"", "Rabattcode"}, {"", "Gutscheincode"},
            {"", "Kortingscode"}, {"", "Kod pocztowy"}, {"", "Kod rabatowy"}, {"", "Почтовый индекс"}, {"", "Промокод"}, {"", "Поштовий індекс"},
            {"", "Posta kodu"}, {"", "İndirim kodu"}, {"", "Kode pos"}, {"", "Kode promo"}, {"", "Mã giảm giá"}, {"", "Mã bưu điện"}, {"", "PSČ"},
            {"", "الرمز البريدي"}, {"", "رمز الخصم"}, {"", "邮政编码"}, {"", "优惠码"}, {"", "郵便番号"}, {"", "クーポンコード"}, {"", "우편번호"}, {"", "할인 코드"},
            // editors
            {"com.ide:id/code_editor", "Source code"}, {"com.ide:id/editor", "HTML code"}, {"com.ide:id/codeInput", "Write your code here"},
            // pins that are put somewhere
            {"", "Pin a message"}, {"com.chat:id/pin_message", ""}, {"com.pinterest:id/title", "Pin title"}, {"com.pinterest:id/pin_description", "Tell everyone what your Pin is about"},
            {"", "Search Pinterest"}, {"", "Name this pin"}, {"com.maps:id/pin_label", "Label"}, {"", "Drop a pin"}, {"", "Pinned note"}, {"", "Game PIN"},
            {"", "Opinion"}, {"", "Spinner"}, {"", "Dung lượng pin"}, {"com.app:id/shipping_address", "Shipping address"},
            // cards nobody pays with, and other numbers
            {"", "Loyalty card number"}, {"com.shop:id/loyalty_card", "Card number"}, {"", "Library card number"}, {"", "Gift card number"}, {"", "Card title"},
            {"", "Numéro de carte de fidélité"}, {"", "会员卡号"}, {"", "ポイントカード番号"}, {"", "Business card"}, {"", "Phone number"}, {"", "Account number"},
            {"", "Order number"}, {"", "Expiry date"}, {"", "Passport number"}, {"", "Valid until"}, {"", "Trello card name"},
            {"", "PAN number"}, {"", "PAN card number"}, {"", "Aadhaar card number"}, {"", "Metro card number"},
            // whole dates, and months that are no card's
            {"", "Date of birth (DD/MM/YY)"}, {"", "JJ/MM/AA"}, {"", "TT.MM.JJ"}, {"", "Start date (MM/YY)"}, {"", "Valid through"},
            // who gets the new password or the code
            {"", "Enter your email to reset your password"}, {"com.app:id/reset_password_email", "Email"}, {"com.app:id/forgot_password_input", "Email address"},
            {"", "Adresse e-mail pour réinitialiser votre mot de passe"}, {"", "Phone number to receive OTP"}, {"com.app:id/otp_phone_number", "Phone number"},
            {"", "We'll send a verification code to this phone number"},
            // more pins that are put somewhere, and words that are a password only in another language
            {"", "New pin"}, {"", "Create Pin"}, {"", "My pins"}, {"com.pinterest:id/new_pin", ""}, {"com.pinterest:id/pin", "Pin"},
            {"", "Parola chiave"}, {"", "Inserisci una parola"}, {"", "订单确认码"}, {"", "予約確認番号"},
            {"", "Two-step instructions"},
            // searches, and what only speaks of one
            {"", "Search"}, {"", "Search passwords"}, {"com.vault:id/search_box", "Password"}, {"", "Suche"}, {"", "搜索验证码"}, {"", "Rechercher un mot de passe"},
            {"", "Password hint"}, {"", "Message OTP Bank"}, {"", "Tan"}, {"", "Compass"}, {"", "Passenger name"}, {"", "Passport"}, {"", "Senior"}, {"", "Paroles"},
            {"", "Username"}, {"", "Email"}, {"", "Two factors to consider"}, {"", "Security question"}, {"", "One-time donation amount"},
    };

    private static final int TEXT = 1, NUMBER = 2, TEXT_PASSWORD = 0x81, VISIBLE = 0x91, WEB_PASSWORD = 0xe1, NUMBER_PASSWORD = 0x12;

    public static void main(String[] args) {
        table(PASSWORD, SecretField.PASSWORD);
        table(CODE, SecretField.CODE);
        table(CARD, SecretField.CARD);
        table(OPEN, null);

        // Android's own marks
        check("a password field", of(true, TEXT, false, false, "", "", ""), SecretField.PASSWORD);
        check("marked sensitive", of(false, TEXT, true, false, "", "", "Notes"), SecretField.PASSWORD);
        check("text password", of(false, TEXT_PASSWORD, false, false, "", "", ""), SecretField.PASSWORD);
        check("web password", of(false, WEB_PASSWORD, false, false, "", "", ""), SecretField.PASSWORD);
        check("number password", of(false, NUMBER_PASSWORD, false, false, "", "", ""), SecretField.PASSWORD);
        check("  for an amount, with only digits on the keyboard", of(false, NUMBER_PASSWORD, false, false, "", "com.pay:id/amount", "0.00"), null);
        check("  for a postcode", of(false, NUMBER_PASSWORD, false, false, "", "", "Enter pincode"), null);
        check("a visible password's type is only no suggestions", of(false, VISIBLE, false, false, "", "com.term:id/line", ""), null);
        check("  with its words it is one", of(false, VISIBLE, false, false, "", "", "Password"), SecretField.PASSWORD);
        check("a new pin with a number's keyboard", of(false, NUMBER, false, false, "", "", "New pin"), SecretField.PASSWORD);
        check("a number", of(false, NUMBER, false, false, "", "", "Code"), null);
        // a message, a note or an editor names what it is about
        check("a message about a code", of(false, TEXT, false, true, "", "", "Message: verification code"), null);
        check("  not when it is marked", of(false, TEXT, true, true, "", "", ""), SecretField.PASSWORD);

        // what fills it in by itself
        check("one-time-code", of(false, 0, false, false, "one-time-code", "", ""), SecretField.CODE);
        check("smsOTPCode", of(false, 0, false, false, "smsOTPCode", "", "Code"), SecretField.CODE);
        check("cc-exp-month", of(false, 0, false, false, "section-pay cc-exp-month", "", "Month"), SecretField.CARD);
        check("creditCardNumber", of(false, 0, false, false, "creditCardNumber", "", ""), SecretField.CARD);
        check("cc-type", of(false, 0, false, false, "cc-type", "", "Card"), null);
        check("current-password", of(false, 0, false, false, "current-password", "", ""), SecretField.PASSWORD);
        check("postal-code", of(false, 0, false, false, "postal-code", "", ""), null);
        check("postalCode", of(false, 0, false, false, "postalCode", "", ""), null);

        // a page's field has a name beside its id, and a label can be any length
        check("the name says it", SecretField.kind(false, 0, false, false, null, new String[]{"field7", "userPin"}, "", null), SecretField.PASSWORD);
        check("nothing known", SecretField.kind(false, 0, false, false, null, new String[]{null}, (String) null), null);
        StringBuilder pin = new StringBuilder();
        for (int i = 0; i < 50_000; i++) pin.append("enter the ");
        check("a very long label", SecretField.kind(false, 0, false, false, null, new String[]{pin.toString()}, pin.toString()), null);

        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void table(String[][] fields, String want) {
        for (String[] f : fields) check(f[0] + " “" + f[1] + "”", of(false, TEXT, false, false, "", f[0], f[1]), want);
    }

    private static String of(boolean password, int type, boolean sensitive, boolean multiLine, String autofill, String id, String hint) {
        return SecretField.kind(password, type, sensitive, multiLine, autofill, new String[]{id}, hint, null);
    }

    private static void check(String what, String got, String want) {
        n++;
        if (want == null ? got == null : want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", not " + want);
    }
}
