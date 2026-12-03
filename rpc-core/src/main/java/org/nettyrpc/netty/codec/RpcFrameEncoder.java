package org.nettyrpc.netty.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.EncoderException;
import io.netty.handler.codec.MessageToByteEncoder;
import org.common.utils.KryoSerializer;

public abstract class RpcFrameEncoder<T> extends MessageToByteEncoder<T> {
    private final int messageType;

    protected RpcFrameEncoder(Class<T> messageClass, int messageType) {
        super(messageClass);
        this.messageType = messageType;
    }

    @Override
    protected final void encode(ChannelHandlerContext ctx, T message, ByteBuf out) {
        byte[] body = KryoSerializer.serialize(message);
        if (body.length <= 0 || body.length > RpcProtocol.MAX_BODY_LENGTH) {
            throw new EncoderException("Invalid RPC body length: " + body.length);
        }

        out.writeInt(RpcProtocol.MAGIC);
        out.writeByte(RpcProtocol.VERSION);
        out.writeByte(messageType);
        out.writeByte(RpcProtocol.KRYO);
        out.writeInt(body.length);
        out.writeBytes(body);
    }
}
