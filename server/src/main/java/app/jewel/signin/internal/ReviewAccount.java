package app.jewel.signin.internal;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Mobile;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One number with a fixed code, so that an app store reviewer can sign in without an Indian phone (FR-SGN-12).
 * It opens demonstration shops only.
 */
@Component
public class ReviewAccount {

    private final String mobile;
    private final String code;

    ReviewAccount(@Value("${jewel.review.mobile}") String mobile, @Value("${jewel.review.code}") String code) {
        if (mobile.isBlank() && code.isBlank()) {
            this.mobile = null;
            this.code = null;
            return;
        }
        if (!code.matches("[0-9]{6}")) {
            throw new IllegalStateException("jewel.review.code must be 6 digits when jewel.review.mobile is set");
        }
        try {
            this.mobile = Mobile.normalise(mobile);
        } catch (ApiException e) {
            throw new IllegalStateException("jewel.review.mobile is not an Indian mobile number");
        }
        this.code = code;
    }

    /** The fixed code, or empty when this number must be treated like any other. */
    public Optional<String> code(String number, boolean platformAdmin, List<ShopAccess> shops) {
        boolean applies = number.equals(mobile) && !platformAdmin
                && !shops.isEmpty() && shops.stream().allMatch(ShopAccess::demo);
        return applies ? Optional.of(code) : Optional.empty();
    }
}
