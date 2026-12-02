package com.privatedns.app;

import java.net.InetAddress;
import java.net.UnknownHostException;

/* JADX INFO: loaded from: classes.dex */
final class DnsPacket {
    private DnsPacket() {
    }

    static InetAddress readAddress(byte[] bArr, int i) {
        try {
            byte[] bArr2 = new byte[4];
            System.arraycopy(bArr, i, bArr2, 0, 4);
            return InetAddress.getByAddress(bArr2);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    static byte[] reply(byte[] bArr, byte[] bArr2, int i, byte[] bArr3) {
        int length = bArr3.length + 28;
        byte[] bArr4 = new byte[length];
        bArr4[0] = 69;
        bArr4[1] = 0;
        bArr4[2] = (byte) (length >> 8);
        bArr4[3] = (byte) length;
        bArr4[4] = 0;
        bArr4[5] = 0;
        bArr4[6] = 64;
        bArr4[7] = 0;
        bArr4[8] = 64;
        bArr4[9] = 17;
        System.arraycopy(bArr2, 0, bArr4, 12, 4);
        System.arraycopy(bArr, 0, bArr4, 16, 4);
        int iChecksum = checksum(bArr4, 0, 20);
        bArr4[10] = (byte) (iChecksum >> 8);
        bArr4[11] = (byte) iChecksum;
        bArr4[20] = 0;
        bArr4[21] = 53;
        bArr4[22] = (byte) (i >> 8);
        bArr4[23] = (byte) i;
        int length2 = bArr3.length + 8;
        bArr4[24] = (byte) (length2 >> 8);
        bArr4[25] = (byte) length2;
        bArr4[26] = 0;
        bArr4[27] = 0;
        System.arraycopy(bArr3, 0, bArr4, 28, bArr3.length);
        return bArr4;
    }

    static byte[] servfail(byte[] bArr) {
        if (bArr.length < 12) {
            return bArr;
        }
        int iQuestionEnd = questionEnd(bArr);
        int length = iQuestionEnd >= 0 ? iQuestionEnd : 12;
        if (bArr.length < length) {
            length = bArr.length;
        }
        byte[] bArr2 = new byte[length];
        System.arraycopy(bArr, 0, bArr2, 0, length);
        bArr2[2] = (byte) (bArr2[2] | 128);
        bArr2[3] = (byte) ((bArr2[3] & 240) | 130);
        bArr2[6] = 0;
        bArr2[7] = 0;
        bArr2[8] = 0;
        bArr2[9] = 0;
        bArr2[10] = 0;
        bArr2[11] = 0;
        return bArr2;
    }

    private static int questionEnd(byte[] bArr) {
        int i = ((bArr[4] & 255) << 8) | (bArr[5] & 255);
        if (i < 1 || i > 8) {
            return -1;
        }
        int i2 = 12;
        for (int i3 = 0; i3 < i; i3++) {
            while (i2 < bArr.length) {
                int i4 = bArr[i2] & 255;
                i2++;
                if (i4 == 0) {
                    break;
                }
                if (i4 > 63) {
                    return -1;
                }
                i2 += i4;
            }
            i2 += 4;
            if (i2 > bArr.length) {
                return -1;
            }
        }
        return i2;
    }

    private static int checksum(byte[] bArr, int i, int i2) {
        long j = 0;
        for (int i3 = 0; i3 < i2; i3 += 2) {
            int i4 = i + i3;
            j += (long) ((i3 + 1 < i2 ? bArr[i4 + 1] & 255 : 0) | ((bArr[i4] & 255) << 8));
        }
        while (true) {
            long j2 = j >> 16;
            if (j2 != 0) {
                j = (65535 & j) + j2;
            } else {
                return (int) ((~j) & 65535);
            }
        }
    }
}
