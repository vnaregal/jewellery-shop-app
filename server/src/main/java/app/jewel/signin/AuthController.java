package app.jewel.signin;

import app.jewel.shared.access.Open;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final SignIn signIn;
    private final ClientAddress address;

    AuthController(SignIn signIn, ClientAddress address) {
        this.signIn = signIn;
        this.address = address;
    }

    record OtpAsk(@NotBlank String mobile, @NotBlank @Size(max = 100) String installId) {
    }

    @Open
    @PostMapping("/otp/request")
    OtpRequested requestOtp(@Valid @RequestBody OtpAsk body, HttpServletRequest request) {
        return signIn.requestOtp(body.mobile(), body.installId(), address.of(request));
    }
}
