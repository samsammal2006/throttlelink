package com.throttlelink.link;

/** Domain exceptions. The web layer maps them to HTTP status codes. */
public final class LinkExceptions {

    private LinkExceptions() {
    }

    /** The target URL is not acceptable (bad syntax, wrong scheme, private/loopback target, ...). -> 400 */
    public static class InvalidUrlException extends RuntimeException {
        public InvalidUrlException(String message) {
            super(message);
        }
    }

    /** Another request field (alias, expiry) is not acceptable. -> 400 */
    public static class InvalidRequestException extends RuntimeException {
        public InvalidRequestException(String message) {
            super(message);
        }
    }

    /** The requested custom alias already exists. -> 409 */
    public static class AliasTakenException extends RuntimeException {
        public AliasTakenException(String alias) {
            super("Alias '" + alias + "' is already taken");
        }
    }

    /** No link with that code. -> 404 */
    public static class LinkNotFoundException extends RuntimeException {
        public LinkNotFoundException(String code) {
            super("No link found for code '" + code + "'");
        }
    }

    /** The link existed but has expired. -> 410 */
    public static class LinkExpiredException extends RuntimeException {
        public LinkExpiredException(String code) {
            super("Link '" + code + "' has expired");
        }
    }
}
