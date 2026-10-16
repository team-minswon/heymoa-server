package com.heymoa.auth.presentation.api.security

import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.util.HtmlUtils
import java.util.UUID

/** 앱 주소로 직접 redirect하면 브라우저에는 공급자의 로딩 문서가 남을 수 있습니다. */
internal object DesktopAuthCompletionPage {
    fun write(response: HttpServletResponse, callback: String): Boolean {
        if (!callback.startsWith("app.heymoa:/auth/callback?")) return false
        val failed = callback.contains("error=")
        val title = if (failed) "로그인을 마치지 못했습니다" else "브라우저 인증을 마쳤습니다"
        val description = if (failed) "HeyMoa 앱으로 돌아가 다시 로그인해 주세요." else "HeyMoa 앱에서 계속해 주세요. 이 탭은 닫아도 됩니다."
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
            <html lang="ko"><head><meta charset="UTF-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="robots" content="noindex,nofollow"><title>HeyMoa · 로그인</title>
            <style nonce="$nonce">
            *{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;
            background:#fafafa;color:#272522;font:16px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
            main{max-width:560px;padding:40px 24px;text-align:center}h1{font-size:26px;letter-spacing:-.6px}
            p{color:#6b6661}a{display:inline-block;margin-top:16px;padding:10px 22px;border-radius:10px;
            background:#272522;color:white;text-decoration:none}a:focus-visible{outline:3px solid #9e89ff;outline-offset:3px}
            </style></head><body><main><strong>HeyMoa</strong><h1>$title</h1><p>$description</p>
            <a id="open-app" href="${HtmlUtils.htmlEscape(callback)}">HeyMoa 앱 열기</a></main>
            <script nonce="$nonce">
            history.replaceState(null, "", location.pathname);
            window.addEventListener("load", function () {
              window.location.href = document.getElementById("open-app").href;
            }, { once: true });
            </script></body></html>
            """.trimIndent(),
        )
        return true
    }
}
