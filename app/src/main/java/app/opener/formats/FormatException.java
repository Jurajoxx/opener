package app.opener.formats;

import java.io.IOException;

/** The file is damaged or uses a feature this viewer does not support. */
public class FormatException extends IOException {
    public FormatException(String message) {
        super(message);
    }
}
