package org.nettyrpc.netty.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.CorruptedFrameException;
import org.common.utils.KryoSerializer;

import java.util.List;

public abstract class RpcFrameDecoder<T> extends ByteToMessageDecoder {
    private final Class<T> messageClass;
    private final int messageType;

    protected RpcFrameDecoder(Class<T> messageClass, int messageType) {
        this.messageClass = messageClass;
        this.messageType = messageType;
    }

    @Override
    protected final void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < RpcProtocol.HEADER_LENGTH) {
            return;
        }

        int start = in.readerIndex();
        try {
            int bodyLength = readBodyLength(in, start);
            if (in.readableBytes() < RpcProtocol.HEADER_LENGTH + bodyLength) {
                return;
            }

            in.skipBytes(RpcProtocol.HEADER_LENGTH);
            byte[] body = new byte[bodyLength];
            in.readBytes(body);
            T message = KryoSerializer.deserialize(body, messageClass);
            if (message == null) {
                throw new CorruptedFrameException("RPC body is null");
            }
            out.add(message);
        } catch (RuntimeException cause) {
            // Discard the buffered bytes before closing so they are not decoded again on channelInactive.
            in.skipBytes(in.readableBytes());
            ctx.close();
            throw new CorruptedFrameException("Invalid RPC frame: " + cause.getMessage(), cause);
        }
    }

    private int readBodyLength(ByteBuf in, int start) {
        if (in.getInt(start) != RpcProtocol.MAGIC) {
            throw new CorruptedFrameException("Invalid RPC magic");
        }

        int version = in.getUnsignedByte(start + RpcProtocol.VERSION_OFFSET);
        if (version != RpcProtocol.VERSION) {
            throw new CorruptedFrameException("Unsupported RPC protocol version: " + version);
        }

        int receivedType = in.getUnsignedByte(start + RpcProtocol.TYPE_OFFSET);
        if (receivedType != messageType) {
            throw new CorruptedFrameException("Unexpected RPC message type: " + receivedType);
        }

        int serializer = in.getUnsignedByte(start + RpcProtocol.SERIALIZER_OFFSET);
        if (serializer != RpcProtocol.KRYO) {
            throw new CorruptedFrameException("Unsupported RPC serializer: " + serializer);
        }

        int bodyLength = in.getInt(start + RpcProtocol.BODY_LENGTH_OFFSET);
        if (bodyLength <= 0 || bodyLength > RpcProtocol.MAX_BODY_LENGTH) {
            throw new CorruptedFrameException("Invalid RPC body length: " + bodyLength);
        }
        return bodyLength;
    }
}
