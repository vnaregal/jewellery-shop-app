package app.jewel.signin;

import app.jewel.shared.access.SignedIn;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController {

    private final SignIn signIn;

    MeController(SignIn signIn) {
        this.signIn = signIn;
    }

    @SignedIn
    @GetMapping("/api/v1/me")
    Me me(@AuthenticationPrincipal Principal person) {
        return signIn.me(person);
    }
}
