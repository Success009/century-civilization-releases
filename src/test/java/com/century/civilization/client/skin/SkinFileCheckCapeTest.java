package com.century.civilization.client.skin;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SkinFileCheckCapeTest {

    private static byte[] png(int w, int h, int depth, int colorType, int interlace) {
        byte[] d = new byte[33];
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(sig, 0, d, 0, 8);
        d[11] = 13;
        d[12] = 'I';
        d[13] = 'H';
        d[14] = 'D';
        d[15] = 'R';
        putInt(d, 16, w);
        putInt(d, 20, h);
        d[24] = (byte) depth;
        d[25] = (byte) colorType;
        d[28] = (byte) interlace;
        return d;
    }

    private static void putInt(byte[] d, int off, int v) {
        d[off] = (byte) (v >>> 24);
        d[off + 1] = (byte) (v >>> 16);
        d[off + 2] = (byte) (v >>> 8);
        d[off + 3] = (byte) v;
    }

    @Test
    void validCapeIsAccepted() {
        assertNull(SkinFileCheck.checkCape(png(64, 32, 8, 6, 0)));
        assertNull(SkinFileCheck.checkCape(png(64, 32, 8, 2, 0)));
    }

    @Test
    void skinSizedFileIsRejectedAsCape() {
        assertNotNull(SkinFileCheck.checkCape(png(64, 64, 8, 6, 0)));
    }

    @Test
    void capeSizedFileIsRejectedAsSkin() {
        assertNotNull(SkinFileCheck.check(png(64, 32, 8, 6, 0)));
    }

    @Test
    void wrongDepthColorTypeAndInterlaceAreRejected() {
        assertNotNull(SkinFileCheck.checkCape(png(64, 32, 16, 6, 0)));
        assertNotNull(SkinFileCheck.checkCape(png(64, 32, 8, 3, 0)));
        assertNotNull(SkinFileCheck.checkCape(png(64, 32, 8, 6, 1)));
    }

    @Test
    void nullEmptyAndNonPngAreRejected() {
        assertNotNull(SkinFileCheck.checkCape(null));
        assertNotNull(SkinFileCheck.checkCape(new byte[0]));
        assertNotNull(SkinFileCheck.checkCape(new byte[40]));
        assertNotNull(SkinFileCheck.checkCape(new byte[10]));
    }

    @Test
    void tooBigIsRejected() {
        assertNotNull(SkinFileCheck.checkCape(new byte[SkinFileCheck.MAX_BYTES + 1]));
    }

    @Test
    void looksLikeCapeOnlyForSixtyFourByThirtyTwo() {
        assertTrue(SkinFileCheck.looksLikeCape(png(64, 32, 8, 6, 0)));
        assertFalse(SkinFileCheck.looksLikeCape(png(64, 64, 8, 6, 0)));
        assertFalse(SkinFileCheck.looksLikeCape(null));
        assertFalse(SkinFileCheck.looksLikeCape(new byte[40]));
    }

    @Test
    void capeUploadBodyUsesCapeField() {
        String body = new String(SkinUploader.buildMultipart("b", "cape", "c.png", new byte[]{1, 2, 3}),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(body.contains("name=\"cape\""));
        assertFalse(body.contains("name=\"skin\""));
    }
}
