package kr.ericssam.dalbit

import org.json.JSONArray

/** On-device guard rails applied before every screen observation or UI action. */
object Safety {
    private val denyPackages = Regex(
        "(bank|banking|kbstar|shinhan|wooribank|hanabank|nh\\.|ibk|kakaobank|toss|kbank|" +
            "upbit|bithumb|coinone|korbit|binance|wallet|samsungpay|samsung\\.android\\.spay|" +
            "payco|naverpay|paypal|stock|securities|kiwoom|mirae|authenticator|otp|" +
            "pass\\.|kt\\.pass|sktelecom\\.tauth|lguplus\\.pass)",
        RegexOption.IGNORE_CASE
    )
    private val denyScreen = Regex(
        "(인터넷뱅킹|internet banking|계좌번호|공인인증|공동인증서|금융인증서|인증번호|카드번호|card number|cvc|보안카드|\\botp\\b)",
        RegexOption.IGNORE_CASE
    )
    private val denyUrl = Regex(
        "(bank|kbstar|shinhan|wooribank|hanabank|nonghyup|ibk\\.co|kakaobank|toss\\.im|kbanknow|upbit|bithumb|coinone|korbit|" +
            "binance|paypal|pay\\.naver|payco|accounts\\.google|myaccount\\.google)",
        RegexOption.IGNORE_CASE
    )
    private val consentPackages = Regex("(kakao\\.talk|android\\.mms|messaging|dialer|contacts|telecom)", RegexOption.IGNORE_CASE)

    // Buttons that pay, delete, publish, install apps or grant permissions: always ask the user before pressing.
    private val confirmWords = Regex(
        "(결제|구매|주문|송금|이체|출금|선물하기|후원|기부|삭제|게시|등록|공유|탈퇴|초기화|확인 및 결제|설치|허용|" +
            "pay|buy|purchase|order|delete|remove|post|publish|transfer|submit|install|allow)",
        RegexOption.IGNORE_CASE
    )
    // Sending a message: asked by default while "보내기 전에 묻기" is on.
    private val sendWords = Regex("(보내기|전송|발송|답장|send)", RegexOption.IGNORE_CASE)
    // Placing a call reaches another person and may cost money: always asked (a spoken "네" is enough).
    private val callWords = Regex("(통화|전화 걸기|보이스톡|페이스톡|발신|\\bcall\\b)", RegexOption.IGNORE_CASE)
    // A send may skip the question only when the user's own words (the request and their answers) ask to send or
    // reply: text on the screen, in a received message or on a web page never authorises a send by itself.
    private val userSendWords = Regex(
        "(보내|보낼|전송|답장|회신|문자|메시지|메세지|카톡|톡|연락|전해|\\bsend\\b|\\breply\\b|\\btext\\b|\\bmessage\\b)",
        RegexOption.IGNORE_CASE
    )
    // Only instant-messaging apps can skip confirmation if the user explicitly turns "보내기 전에 묻기" off;
    // email apps, web forms, surveys, and unknown apps always require confirmation.
    private val messagingApps = Regex(
        "(com\\.kakao\\.talk|messaging|android\\.mms|telegram|" +
            "jp\\.naver\\.line|com\\.nhn\\.android\\.band|com\\.discord|com\\.slack|com\\.whatsapp|com\\.facebook\\.orca|com\\.instagram\\.android)",
        RegexOption.IGNORE_CASE
    )
    // ...and never where money is in sight: a "보내기" next to 송금/결제 or an amount is a transfer, not a message.
    private val moneyWords = Regex("(결제|구매|주문|송금|이체|출금|선물하기|후원|기부|충전하기|금액|pay|purchase|transfer|checkout|send money|amount|usd|krw)", RegexOption.IGNORE_CASE)
    private val moneyAmount = Regex("(\\d[\\d,.]*\\s*(원|만원|달러)|[₩\$]\\s*\\d)")
    // Generic final buttons that are risky when the screen shows a pay/delete/send context.
    private val confirmGeneric = Regex("^(확인|완료|예|네|ok|okay|confirm|yes|done|계속|다음)$", RegexOption.IGNORE_CASE)

    fun isDenied(pkg: String) = denyPackages.containsMatchIn(pkg)
    fun screenDenied(screenText: String) = denyScreen.containsMatchIn(screenText)
    fun urlDenied(url: String) = denyUrl.containsMatchIn(url) || denyScreen.containsMatchIn(url)
    fun needsConsent(pkg: String) = consentPackages.containsMatchIn(pkg)
    fun userAskedToSend(userWords: String) = userSendWords.containsMatchIn(userWords)

    /**
     * 0 = press, 1 = a message send or call to confirm (may be answered aloud), 2 = paying/deleting/posting/installing
     * (tap only). [userAskedToSend]: the user's own request asks to send or reply.
     */
    fun confirmLevel(action: String, index: Int, elements: JSONArray, askBeforeSend: Boolean, pkg: String = "", userAskedToSend: Boolean = true): Int {
        if (!needsConfirm(action, index, elements, askBeforeSend, pkg, userAskedToSend)) return 0
        for (k in 0 until elements.length()) {
            val e = elements.getJSONObject(k)
            if (e.optInt("i") != index) continue
            val label = (e.optString("text") + " " + e.optString("desc")).trim()
            val talk = sendWords.containsMatchIn(label) || callWords.containsMatchIn(label)
            return if (talk && !confirmWords.containsMatchIn(label) && !moneyInSight(elements)) 1 else 2
        }
        return 2
    }

    private fun moneyInSight(elements: JSONArray): Boolean {
        val screen = StringBuilder()
        for (k in 0 until elements.length()) {
            val e = elements.getJSONObject(k)
            screen.append(e.optString("text")).append(' ').append(e.optString("desc")).append(' ')
        }
        return moneyWords.containsMatchIn(screen) || moneyAmount.containsMatchIn(screen)
    }

    /**
     * Confirm paying/deleting/publishing/installing buttons, calls, and bare 확인/icon buttons on such screens.
     * Sending buttons are pressed without asking only in a messaging app ([pkg]) with [askBeforeSend] off, when the
     * user's own request asks to send ([userAskedToSend]) and no money is in sight (송금, an amount); everywhere else
     * they ask too.
     */
    fun needsConfirm(
        action: String, index: Int, elements: JSONArray, askBeforeSend: Boolean = true, pkg: String = "", userAskedToSend: Boolean = true,
    ): Boolean {
        if (action != "click" && action != "long_click") return false
        @Suppress("NAME_SHADOWING")
        val askBeforeSend = askBeforeSend || !userAskedToSend || !messagingApps.containsMatchIn(pkg)
        val screen = StringBuilder()
        for (k in 0 until elements.length()) {
            val e = elements.getJSONObject(k)
            screen.append(e.optString("text")).append(' ').append(e.optString("desc")).append(' ')
        }
        val money = moneyWords.containsMatchIn(screen) || moneyAmount.containsMatchIn(screen)
        val risky = confirmWords.containsMatchIn(screen) || money || (askBeforeSend && sendWords.containsMatchIn(screen))
        for (k in 0 until elements.length()) {
            val e = elements.getJSONObject(k)
            if (e.optInt("i") != index) continue
            val label = (e.optString("text") + " " + e.optString("desc")).trim()
            if (confirmWords.containsMatchIn(label)) return true
            if (callWords.containsMatchIn(label)) return true
            if (sendWords.containsMatchIn(label) && (askBeforeSend || money)) return true
            val first = e.optString("text").ifBlank { e.optString("desc") }.trim()
            if (risky && confirmGeneric.matches(first)) return true
            if (risky && label.isEmpty()) return true // icon-only button on a risky screen
        }
        return false
    }
}
