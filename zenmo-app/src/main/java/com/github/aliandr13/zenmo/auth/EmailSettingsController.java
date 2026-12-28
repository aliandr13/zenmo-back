package com.github.aliandr13.zenmo.auth;

import com.github.aliandr13.zenmo.auth.dto.EmailSettingsResponse;
import com.github.aliandr13.zenmo.security.AuthFacade;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for the current user's email address. Not under {@code /api/auth}, which is public.
 */
@RestController
@RequestMapping("/api/email-settings")
@RequiredArgsConstructor
public class EmailSettingsController {

    private final EmailVerificationService verificationService;
    private final AuthGate authGate;
    private final AuthFacade authFacade;

    /**
     * Returns the address and whether it is confirmed.
     */
    @GetMapping
    public ResponseEntity<EmailSettingsResponse> get() {
        return ResponseEntity.ok(verificationService.settings(authFacade.currentUser().userId()));
    }

    /**
     * Sends another confirmation link. 409 when the API doesn't send email, 429 over the limit per user.
     */
    @PostMapping("/verification")
    public ResponseEntity<Void> sendVerificationEmail(HttpServletRequest httpRequest) {
        UUID userId = authFacade.currentUser().userId();
        authGate.sendVerificationEmail(userId, ClientIp.of(httpRequest),
                () -> verificationService.sendVerificationEmail(userId));
        return ResponseEntity.noContent().build();
    }
}
