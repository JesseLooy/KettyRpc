package org.nettyrpc.netty.codec;

public final class RpcProtocol {
    public static final int REQUEST = 1;
    public static final int RESPONSE = 2;

    static final int MAGIC = 0x4B525043; // ASCII KRPC
    static final int VERSION = 1;
    static final int KRYO = 1;
    static final int MAX_BODY_LENGTH = 1024 * 1024;

    // Big-endian magic(4), version(1), message type(1), serializer(1), body length(4).
    static final int VERSION_OFFSET = Integer.BYTES;
    static final int TYPE_OFFSET = VERSION_OFFSET + 1;
    static final int SERIALIZER_OFFSET = TYPE_OFFSET + 1;
    static final int BODY_LENGTH_OFFSET = SERIALIZER_OFFSET + 1;
    static final int HEADER_LENGTH = BODY_LENGTH_OFFSET + Integer.BYTES;

    private RpcProtocol() {
    }
}
