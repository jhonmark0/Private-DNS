package com.privatedns.app;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

final class PlainResolver {
    private PlainResolver() {
    }

    static byte[] resolve(byte[] query, String[] servers, int timeoutMs) {
        for (String server : servers) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                socket.setSoTimeout(timeoutMs);
                InetAddress address = InetAddress.getByName(server);
                socket.send(new DatagramPacket(query, query.length, address, 53));
                byte[] buffer = new byte[4096];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                if (packet.getLength() < 12) {
                    continue;
                }
                byte[] reply = new byte[packet.getLength()];
                System.arraycopy(packet.getData(), packet.getOffset(), reply, 0, reply.length);
                return reply;
            } catch (Exception ignored) {
                // try the next server
            } finally {
                if (socket != null) {
                    socket.close();
                }
            }
        }
        return null;
    }
}
