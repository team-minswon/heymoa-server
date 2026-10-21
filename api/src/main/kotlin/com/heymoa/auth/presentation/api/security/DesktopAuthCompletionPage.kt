package com.heymoa.auth.presentation.api.security

import com.heymoa.shared.domain.Language
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.util.HtmlUtils
import java.util.UUID

/** 앱 주소로 직접 redirect하면 브라우저에는 공급자의 로딩 문서가 남을 수 있습니다. */
internal object DesktopAuthCompletionPage {
    /** [language] 는 앱이 로그인을 시작할 때 보낸 언어다. 없으면(구버전 앱) 한국어로 그린다(PRO-65). */
    fun write(response: HttpServletResponse, callback: String, language: Language? = null): Boolean {
        if (!callback.startsWith("app.heymoa:/auth/callback?")) return false
        val failed = callback.contains("error=")
        val text = if (language == Language.EN) EN else KO
        val title = if (failed) text.failedTitle else text.successTitle
        val description = if (failed) text.failedDescription else text.successDescription
        val nonce = UUID.randomUUID().toString()
        response.status = HttpServletResponse.SC_OK
        response.contentType = "text/html;charset=UTF-8"
        response.setHeader("Cache-Control", "no-store")
        response.setHeader("Referrer-Policy", "no-referrer")
        response.setHeader("X-Content-Type-Options", "nosniff")
        response.setHeader(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'nonce-$nonce'; style-src 'nonce-$nonce'; " +
                "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
        )
        response.writer.write(
            """
            <!doctype html>
            <html lang="${text.lang}"><head><meta charset="UTF-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="robots" content="noindex,nofollow"><title>${text.pageTitle}</title>
            <style nonce="$nonce">
            *{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;
            background:#fafafa;color:#272522;font:16px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
            main{max-width:560px;padding:40px 24px;text-align:center}h1{font-size:26px;letter-spacing:-.6px}
            p{color:#6b6661}a{cursor:pointer;display:inline-block;margin-top:16px;padding:10px 22px;border-radius:10px;
            background:#272522;color:white;text-decoration:none}a:focus-visible{outline:3px solid #9e89ff;outline-offset:3px}
            </style></head><body><main><strong>HeyMoa</strong><h1>$title</h1><p>$description</p>
            <a id="open-app" href="${HtmlUtils.htmlEscape(callback)}">${text.openApp}</a></main>
            <script nonce="$nonce">
            // 일회용 code 가 든 콜백은 앱을 연 뒤 DOM 에서 지운다 — 탭이 열려 있는 동안 확장 프로그램이나 개발자 도구에 읽히지 않게.
            // 수동 재열기는 클로저에 둔 값으로 하고, 응답 본문의 href 는 스크립트가 꺼진 환경을 위해 남긴다(응답은 no-store).
            (function () {
              var link = document.getElementById("open-app");
              var target = link.href;
              function openApp() { window.location.href = target; }
              history.replaceState(null, "", location.pathname);
              link.removeAttribute("href");
              link.setAttribute("role", "button");
              link.tabIndex = 0;
              link.addEventListener("click", openApp);
              link.addEventListener("keydown", function (event) {
                if (event.key === "Enter" || event.key === " ") { event.preventDefault(); openApp(); }
              });
              window.addEventListener("load", openApp, { once: true });
            })();
            </script></body></html>
            """.trimIndent(),
        )
        return true
    }

    private class Text(
        val lang: String,
        val pageTitle: String,
        val successTitle: String,
        val successDescription: String,
        val failedTitle: String,
        val failedDescription: String,
        val openApp: String,
    )

    private val KO = Text(
        lang = "ko",
        pageTitle = "HeyMoa · 로그인",
        successTitle = "브라우저 인증을 마쳤습니다",
        successDescription = "HeyMoa 앱에서 계속해 주세요. 이 탭은 닫아도 됩니다.",
        failedTitle = "로그인을 마치지 못했습니다",
        failedDescription = "HeyMoa 앱으로 돌아가 다시 로그인해 주세요.",
        openApp = "HeyMoa 앱 열기",
    )

    private val EN = Text(
        lang = "en",
        pageTitle = "HeyMoa · Sign in",
        successTitle = "You're signed in",
        successDescription = "Continue in the HeyMoa app. You can close this tab.",
        failedTitle = "We couldn't sign you in",
        failedDescription = "Go back to the HeyMoa app and try signing in again.",
        openApp = "Open HeyMoa",
    )
}
