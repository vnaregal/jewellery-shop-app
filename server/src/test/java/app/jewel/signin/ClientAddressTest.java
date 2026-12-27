package app.jewel.signin;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientAddressTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
        "false | 203.0.113.9           | 10.0.0.1",
        "true  | 203.0.113.9           | 203.0.113.9",
        "true  | 1.2.3.4, 203.0.113.9  | 203.0.113.9", // the caller wrote the first, the load balancer the last
        "true  | not-an-address        | 10.0.0.1",
        "true  | -                     | 10.0.0.1"})
    void address(boolean behind, String header, String expected) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        if (header != null) {
            request.addHeader("X-Forwarded-For", header);
        }
        assertThat(new ClientAddress(behind).of(request).getHostAddress()).isEqualTo(expected);
    }
}
