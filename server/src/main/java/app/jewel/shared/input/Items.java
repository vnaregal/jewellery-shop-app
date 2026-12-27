package app.jewel.shared.input;

import java.util.List;

/** A short list, returned whole. */
public record Items<T>(List<T> items) {
}
