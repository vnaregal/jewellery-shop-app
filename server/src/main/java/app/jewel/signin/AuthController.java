package app.jewel.signin;

import app.jewel.shared.access.Open;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private static final String PIN = "[0-9]{4}";

    private final SignIn signIn;
    private final ClientAddress address;

    AuthController(SignIn signIn, ClientAddress address) {
        this.signIn = signIn;
        this.address = address;
    }

    record OtpAsk(@NotBlank String mobile, @NotBlank @Size(max = 100) String installId) {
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

    record PinEntry(@NotNull String setupToken, @NotNull @Pattern(regexp = PIN) String pin,
            @NotNull @Pattern(regexp = "ANDROID|IOS") String platform, @Size(max = 100) String model) {
    }

    @Open
    @PostMapping("/pin")
    Opened setPin(@Valid @RequestBody PinEntry body, HttpServletRequest request) {
        return signIn.setFirstPin(body.setupToken(), body.pin(), body.platform(), body.model(), address.of(request));
    }

    @Open
    @PostMapping("/otp/request")
    OtpRequested requestOtp(@Valid @RequestBody OtpAsk body, HttpServletRequest request) {
        return signIn.requestOtp(body.mobile(), body.installId(), address.of(request));
    }
}
