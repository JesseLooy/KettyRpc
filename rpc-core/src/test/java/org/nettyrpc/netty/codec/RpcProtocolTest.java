package org.nettyrpc.netty.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.CorruptedFrameException;
import io.netty.handler.codec.EncoderException;
import org.common.utils.KryoSerializer;
import org.common.utils.RpcRequest;
import org.common.utils.RpcResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.nettyrpc.netty.client.RpcRequestEncoder;
import org.nettyrpc.netty.client.RpcResponseDecoder;
import org.nettyrpc.netty.server.RpcRequestDecoder;
import org.nettyrpc.netty.server.RpcResponseEncoder;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class RpcProtocolTest {
    private final EmbeddedChannel client = new EmbeddedChannel(new RpcRequestEncoder(), new RpcResponseDecoder());
    private final EmbeddedChannel server = new EmbeddedChannel(new RpcResponseEncoder(), new RpcRequestDecoder());

    @AfterEach
    void releaseChannels() {
        client.finishAndReleaseAll();
        server.finishAndReleaseAll();
    }

    @Test
    void requestDecodesOnlyAfterTheLastByteArrives() {
        var request = new RpcRequest("ExampleService", "echo", new Class<?>[]{String.class},
                new Object[]{"hello"}, "example", "v2");
        request.setRequestId("r1");

        assertTrue(client.writeOutbound(request));
        ByteBuf frame = client.readOutbound();
        try {
            assertEquals(0x4B525043, frame.getInt(0));
            assertEquals(1, frame.getUnsignedByte(4));
            assertEquals(1, frame.getUnsignedByte(5));
            assertEquals(1, frame.getUnsignedByte(6));
            assertEquals(frame.readableBytes() - 11, frame.getInt(7));

            while (frame.readableBytes() > 1) {
                assertFalse(server.writeInbound(frame.readRetainedSlice(1)));
            }
            assertTrue(server.writeInbound(frame.readRetainedSlice(1)));
        } finally {
            frame.release();
        }

        RpcRequest decoded = server.readInbound();
        assertEquals("r1", decoded.getRequestId());
        assertEquals("ExampleService", decoded.getServiceName());
        assertEquals("echo", decoded.getMethodName());
        assertEquals("example", decoded.getGroup());
        assertEquals("v2", decoded.getVersion());
        assertArrayEquals(new Class<?>[]{String.class}, decoded.getParameterTypes());
        assertArrayEquals(new Object[]{"hello"}, decoded.getArgs());
        assertNull(server.readInbound());
    }

    @Test
    void decodesConsecutiveResponsesFromOneBuffer() {
        assertTrue(server.writeOutbound(RpcResponse.success("r1", null), RpcResponse.fail("r2", "rejected")));
        ByteBuf first = server.readOutbound();
        ByteBuf second = server.readOutbound();
        assertEquals(2, first.getUnsignedByte(5));
        assertTrue(client.writeInbound(Unpooled.wrappedBuffer(first, second)));

        RpcResponse success = client.readInbound();
        RpcResponse failure = client.readInbound();
        assertEquals("r1", success.getRequestId());
        assertTrue(success.isSuccess());
        assertNull(success.getData());
        assertEquals("r2", failure.getRequestId());
        assertFalse(failure.isSuccess());
        assertEquals("rejected", failure.getErrorMessage());
        assertNull(client.readInbound());
    }

    @ParameterizedTest
    @CsvSource({
            "TEST, 1, 2, 1,       1, Invalid RPC magic",
            "KRPC, 2, 2, 1,       1, Unsupported RPC protocol version",
            "KRPC, 1, 1, 1,       1, Unexpected RPC message type",
            "KRPC, 1, 2, 2,       1, Unsupported RPC serializer",
            "KRPC, 1, 2, 1,       0, Invalid RPC body length",
            "KRPC, 1, 2, 1,      -1, Invalid RPC body length",
            "KRPC, 1, 2, 1, 1048577, Invalid RPC body length"
    })
    void rejectsAnInvalidHeaderWithoutWaitingForTheBody(
            String magic, int version, int type, int serializer, int bodyLength, String reason) {
        ByteBuf header = Unpooled.buffer(11);
        header.writeCharSequence(magic, StandardCharsets.US_ASCII);
        header.writeByte(version).writeByte(type).writeByte(serializer).writeInt(bodyLength);

        var error = assertThrows(CorruptedFrameException.class, () -> client.writeInbound(header));
        assertTrue(error.getMessage().contains(reason));
        assertFalse(client.isActive());
        assertNull(client.readInbound());
    }

    @Test
    void rejectsABodyThatDoesNotMatchTheMessageType() {
        byte[] body = KryoSerializer.serialize(new RpcRequest());
        ByteBuf frame = Unpooled.buffer(11 + body.length)
                .writeInt(0x4B525043).writeByte(1).writeByte(2).writeByte(1).writeInt(body.length).writeBytes(body);

        assertThrows(CorruptedFrameException.class, () -> client.writeInbound(frame));
        assertFalse(client.isActive());
        assertNull(client.readInbound());
    }

    @Test
    void refusesToEncodeOversizedRequestsAndResponses() {
        byte[] payload = new byte[1024 * 1024];
        var request = new RpcRequest("ExampleService", "echo", new Class<?>[]{byte[].class},
                new Object[]{payload}, "example", "v2");

        assertThrows(EncoderException.class, () -> client.writeOutbound(request));
        assertThrows(EncoderException.class, () -> server.writeOutbound(RpcResponse.success("r1", payload)));
        assertNull(client.readOutbound());
        assertNull(server.readOutbound());
    }
}
