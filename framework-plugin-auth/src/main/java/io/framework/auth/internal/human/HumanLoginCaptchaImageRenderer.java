package io.framework.auth.internal.human;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.stereotype.Component;

/** Presentation adapter for the current SVG CAPTCHA representation. */
@Component
public class HumanLoginCaptchaImageRenderer {
    public String render(String answer) {
        if (answer == null || !answer.matches("^[A-Z2-9]{5}$"))
            throw new IllegalArgumentException("CAPTCHA answer must use the generated alphabet");
        String svg =
                """
            <svg xmlns="http://www.w3.org/2000/svg" width="144" height="48" viewBox="0 0 144 48">
              <rect width="144" height="48" rx="8" fill="#152235"/>
              <path d="M8 36L136 10M4 12L128 40" stroke="#31506f" stroke-width="2"/>
              <text x="72" y="33" text-anchor="middle" font-family="Arial,sans-serif"
                    font-size="24" font-weight="700" letter-spacing="5" fill="#e8f2ff">%s</text>
            </svg>
            """
                        .formatted(answer);
        return "data:image/svg+xml;base64,"
                + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
    }
}
