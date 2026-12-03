package org.nettyrpc.netty.client;

public class RemoteRpcException extends RuntimeException {
    private final String requestId;

    public RemoteRpcException(String requestId, String errorMessage) {
        super("Remote RPC failed, requestId=" + requestId + ", error="
                + (errorMessage == null || errorMessage.isBlank() ? "no error message from server" : errorMessage));
        this.requestId = requestId;
    }

    public String getRequestId() {
        return requestId;
    }
}
