package org.nettyrpc.scan.client.utensil;

public final class NettyVersionDetector {

    private NettyVersionDetector() {
    }

    public static boolean isNetty42() {

        try {

            Class.forName(
                    "io.netty.channel.nio.NioIoHandler",
                    false,
                    Thread.currentThread()
                          .getContextClassLoader()
            );

            return true;

        } catch (ClassNotFoundException e) {

            return false;
        }
    }
}