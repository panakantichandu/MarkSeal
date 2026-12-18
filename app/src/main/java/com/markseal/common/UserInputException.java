package com.markseal.common;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A request the user can fix. The message is safe to show and contains no secrets. Controllers
 * usually catch it and show the message; if one escapes, the response is 400.
 */
@ResponseStatus(HttpStatus.BAD_REQUEST)
public class UserInputException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UserInputException(String message) {
        super(message);
    }
}
