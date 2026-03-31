package org.tradebot.xts;

import lombok.Getter;

@Getter
public class XtsException extends RuntimeException {
  private final String code;

  public XtsException(String message) {
    super(message);
    this.code = "GENERIC_ERROR";
  }

  public XtsException(String message, String code) {
    super(message);
    this.code = code;
  }

  public static class AuthenticationException extends XtsException {
    public AuthenticationException(String message) {
      super(message, "AUTH_ERROR");
    }
  }

  public static class RateLimitException extends XtsException {
    public RateLimitException(String message) {
      super(message, "RATE_LIMIT_ERROR");
    }
  }

  public static class InvalidSessionException extends XtsException {
    public InvalidSessionException(String message) {
      super(message, "INVALID_SESSION");
    }
  }
}
