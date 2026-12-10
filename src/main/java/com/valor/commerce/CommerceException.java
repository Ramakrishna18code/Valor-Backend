package com.valor.commerce;

public class CommerceException extends RuntimeException {
    final int status;
    CommerceException(int status, String message) { super(message); this.status = status; }
    public int getStatus() { return status; }
}
