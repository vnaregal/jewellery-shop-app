package app.jewel.signin;

import app.jewel.shared.access.Open;
import app.jewel.shared.access.SignedIn;
import app.jewel.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private static final String PIN = "[0-9]{4}";
    /** No control characters: PostgreSQL refuses one of them, and none belongs in a name. */
    private static final String PLAIN = "\\P{Cntrl}*";

    private final SignIn signIn;
    private final ClientAddress address;

    AuthController(SignIn signIn, ClientAddress address) {
        this.signIn = signIn;
        this.address = address;
    }

    record OtpAsk(@NotBlank @Size(max = 40) String mobile,
            @NotBlank @Size(max = 100) @Pattern(regexp = PLAIN) String installId) {
    }

    record OtpEntry(@NotNull UUID requestId, @NotNull @Pattern(regexp = "[0-9]{6}") String otp) {
    }

    record SetupToken(String setupToken) {
    }

    @Open
    @PostMapping("/otp/verify")
    SetupToken verifyOtp(@Valid @RequestBody OtpEntry body, HttpServletRequest request) {
        return new SetupToken(signIn.verifyOtp(body.requestId(), body.otp(), address.of(request)));
    }

    /** Either the first four, to set the first PIN on a phone, or the last two, to change it. */
    record PinEntry(@Size(max = 100) String setupToken, @Pattern(regexp = PIN) String pin,
            @Pattern(regexp = "ANDROID|IOS") String platform, @Size(max = 100) @Pattern(regexp = PLAIN) String model,
            @Pattern(regexp = PIN) String currentPin, @Pattern(regexp = PIN) String newPin) {
    }

    @Open
    @PostMapping("/pin")
    ResponseEntity<Opened> setPin(@Valid @RequestBody PinEntry body, @AuthenticationPrincipal Principal person,
            HttpServletRequest request) {
        if ((body.setupToken() == null) == (body.currentPin() == null)) {
            throw ApiException.invalidField("setupToken");
        }
        if (body.setupToken() != null) {
            require("pin", body.pin());
            require("platform", body.platform());
            return ResponseEntity.ok(signIn.setFirstPin(body.setupToken(), body.pin(), body.platform(), body.model(),
                    address.of(request)));
        }
        require("newPin", body.newPin());
        if (person == null) {
            throw new ApiException(401, "SESSION_ENDED");
        }
        signIn.changePin(person, body.currentPin(), body.newPin(), address.of(request));
        return ResponseEntity.noContent().build();
    }

    private static void require(String field, String value) {
        if (value == null) {
            throw ApiException.invalidField(field);
        }
    }

    record PinCheck(@NotBlank @Size(max = 100) String phoneKey, @NotNull @Pattern(regexp = PIN) String pin) {
    }

    /** One of the two: a shop, or {@code true} for the platform administrator's work. */
    record ShopEntry(UUID membershipId, Boolean platform) {
    }

    @SignedIn
    @PostMapping("/select-shop")
    Me selectShop(@Valid @RequestBody ShopEntry body, @AuthenticationPrincipal Principal person) {
        boolean platform = Boolean.TRUE.equals(body.platform());
        if (platform == (body.membershipId() != null)) {
            throw ApiException.invalidField("membershipId");
        }
        return platform ? signIn.choosePlatform(person) : signIn.chooseShop(person, body.membershipId());
    }

    record Refreshed(String token) {
    }

    @SignedIn
    @PostMapping("/refresh")
    Refreshed refresh(@AuthenticationPrincipal Principal person) {
        return new Refreshed(signIn.refresh(person));
    }

    record Leave(@NotNull Boolean removePhone) {
    }

    @SignedIn
    @PostMapping("/logout")
    ResponseEntity<Void> logout(@Valid @RequestBody Leave body, @AuthenticationPrincipal Principal person,
            HttpServletRequest request) {
        signIn.logout(person, body.removePhone(), address.of(request));
        return ResponseEntity.noContent().build();
    }

    @Open
    @PostMapping("/pin/verify")
    Opened verifyPin(@Valid @RequestBody PinCheck body, HttpServletRequest request) {
        return signIn.verifyPin(body.phoneKey(), body.pin(), address.of(request));
    }

    @Open
    @PostMapping("/otp/request")
    OtpRequested requestOtp(@Valid @RequestBody OtpAsk body, HttpServletRequest request) {
        return signIn.requestOtp(body.mobile(), body.installId(), address.of(request));
    }
}
