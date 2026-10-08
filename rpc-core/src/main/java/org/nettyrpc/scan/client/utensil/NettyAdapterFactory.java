package org.nettyrpc.scan.client.utensil;

import org.nettyrpc.scan.client.adaptor.Netty41Adapter;
import org.nettyrpc.scan.client.adaptor.Netty42Adapter;
import org.nettyrpc.scan.client.adaptor.NettyAdapter;

public final class NettyAdapterFactory {

    private static final NettyAdapter ADAPTER = createAdapter();

    private NettyAdapterFactory() {
    }

    public static NettyAdapter getAdapter() {
        return ADAPTER;
    }

    private static NettyAdapter createAdapter() {

        if (NettyVersionDetector.isNetty42()) {

            return new Netty42Adapter();

        }

        return new Netty41Adapter();
    }
}