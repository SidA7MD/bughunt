package app.bughunt.identity.internal;

import app.bughunt.identity.Access;
import app.bughunt.identity.Audience;
import app.bughunt.identity.Caller;
import app.bughunt.platform.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** signIn (ADR 0013), refreshTokens, logout. Token responses are never cached. */
@RestController
class AuthController {

    private static final Set<String> LANGUAGES = Set.of("ar", "fr", "en");

    private final Sessions sessions;

    AuthController(Sessions sessions) {
        this.sessions = sessions;
    }

    /** The account's first interface language follows the request's Accept-Language when it is one of ours. */
    @PostMapping("/v1/auth/sign-ins")
    @Access(Audience.PUBLIC)
    ResponseEntity<Views.AuthTokens> signIn(@Valid @RequestBody SignInRequest body,
            @RequestHeader(name = "Accept-Language", required = false) String acceptLanguage) {
        String language = acceptLanguage != null && LANGUAGES.contains(acceptLanguage) ? acceptLanguage : "en";
        DeviceRegistration device = body.device();
        Sessions.SignedIn signedIn = sessions.signIn(body.email(),
                new Sessions.Device(device.installationId(), device.platform().name(), device.appVersion()), language);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Views.tokens(signedIn));
    }

    @PostMapping("/v1/auth/token-refreshes")
    @Access(Audience.PUBLIC)
    ResponseEntity<Views.AuthTokens> refreshTokens(@Valid @RequestBody TokenRefreshRequest body) {
        Sessions.Refreshed refreshed = sessions.refresh(body.refreshToken());
        if (refreshed.refusal() != null) {
            throw ApiException.of(refreshed.refusal());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Views.tokens(refreshed.signedIn()));
    }

    @PostMapping("/v1/auth/logout")
    @Access(value = Audience.ANY, allowSuspended = true)
    ResponseEntity<Void> logout(Caller caller) {
        sessions.logout(caller.accountId(), caller.sessionId());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    /** {@code SignIn} of the contract. */
    record SignInRequest(@NotNull @Email @Size(max = 254) String email, @NotNull @Valid DeviceRegistration device) {
    }

    /** {@code DeviceRegistration} of the contract. */
    record DeviceRegistration(
            @NotNull UUID installationId,
            @NotNull Platform platform,
            @NotNull @Size(max = 20) @Pattern(regexp = "^\\d+\\.\\d+\\.\\d+$") String appVersion) {
    }

    enum Platform { ANDROID, IOS, WEB }

    /** {@code TokenRefresh} of the contract. */
    record TokenRefreshRequest(@NotNull @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9_-]{43,64}$") String refreshToken) {
    }
}
