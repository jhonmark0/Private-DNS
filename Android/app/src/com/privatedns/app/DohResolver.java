package com.privatedns.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class DohResolver {
    static final String ENDPOINT = "https://dns.controld.com/1zpxdw8bni3";

    private DohResolver() {
    }

    static byte[] resolve(byte[] query, int timeoutMs) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setDoOutput(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Content-Type", "application/dns-message");
            connection.setRequestProperty("Accept", "application/dns-message");
            connection.setFixedLengthStreamingMode(query.length);

            OutputStream body = connection.getOutputStream();
            body.write(query);
            body.close();

            int code = connection.getResponseCode();
            if (code != 200) {
                throw new IOException("DNS endpoint returned " + code);
            }

            InputStream stream = connection.getInputStream();
            ByteArrayOutputStream result = new ByteArrayOutputStream(1024);
            byte[] buffer = new byte[2048];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                result.write(buffer, 0, read);
                if (result.size() > 65535) {
                    throw new IOException("DNS response too large");
                }
            }
            stream.close();
            byte[] answer = result.toByteArray();
            if (answer.length < 12) {
                throw new IOException("Empty DNS response");
            }
            return answer;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
