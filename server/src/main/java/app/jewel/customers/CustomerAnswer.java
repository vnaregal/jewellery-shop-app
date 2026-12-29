package app.jewel.customers;

import app.jewel.customers.internal.CustomerStore.Customer;
import app.jewel.shared.input.Warning;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** One customer as the app gets it. It holds personal details, which {@code toString} leaves out. */
public record CustomerAnswer(@JsonUnwrapped Customer customer, List<Warning> warnings) {

    @Override
    public String toString() {
        return "CustomerAnswer[" + customer.id() + "]";
    }
}
