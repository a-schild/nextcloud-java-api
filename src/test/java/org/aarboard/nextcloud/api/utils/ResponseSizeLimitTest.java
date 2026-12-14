/*
 * Copyright (C) 2026 a.schild
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.aarboard.nextcloud.api.utils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import org.aarboard.nextcloud.api.AuthenticationConfig;
import org.aarboard.nextcloud.api.FakeHttpServer;
import org.aarboard.nextcloud.api.ServerConfig;
import org.apache.http.ContentTooLongException;
import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Unit tests (no Nextcloud needed) for the response size limit.
 */
public class ResponseSizeLimitTest {

    private static final int LIMIT = 2048;

    @After
    public void clearLimit() {
        System.clearProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY);
    }

    /** An OCS answer padded with whitespace to the given size. */
    private static String ocsAnswerOfSize(int size) {
        StringBuilder sb = new StringBuilder(FakeHttpServer.OCS_OK_JSON);
        while (sb.length() < size) {
            sb.append(' ');
        }
        return sb.toString();
    }

    private static FakeHttpServer server(String body, boolean chunked) throws IOException {
        return new FakeHttpServer(ex -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            // 0 = chunked transfer encoding, i.e. no Content-Length header
            ex.sendResponseHeaders(200, chunked ? 0 : bytes.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private static JsonVoidAnswer get(FakeHttpServer server) throws Exception {
        ServerConfig config = new ServerConfig("127.0.0.1", false, server.port(), new AuthenticationConfig("token"));
        return new ConnectorCommon(config)
                .executeGet("ocs/v1.php/cloud/users", JsonAnswerParser.getInstance(JsonVoidAnswer.class))
                .get();
    }

    @Test
    public void responsesWithinTheLimitAreParsed() throws Exception {
        System.setProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY, String.valueOf(LIMIT));
        for (boolean chunked : new boolean[]{false, true}) {
            try (FakeHttpServer server = server(ocsAnswerOfSize(LIMIT - 10), chunked)) {
                assertEquals("ok", get(server).getStatus());
            }
        }
    }

    @Test
    public void responsesOverTheLimitAreRefused() throws Exception {
        System.setProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY, String.valueOf(LIMIT));
        // with Content-Length (refused up front) and chunked (refused while receiving)
        for (boolean chunked : new boolean[]{false, true}) {
            try (FakeHttpServer server = server(ocsAnswerOfSize(LIMIT * 10), chunked)) {
                try {
                    get(server);
                    fail("an oversized response (chunked=" + chunked + ") must be refused");
                } catch (ExecutionException expected) {
                    assertTrue("unexpected cause " + expected.getCause(),
                            expected.getCause() instanceof ContentTooLongException);
                }
            }
        }
    }

    @Test
    public void limitDefaultsAndIgnoresInvalidValues() {
        assertEquals(SizeLimitedInputStream.DEFAULT_MAX_OCS_RESPONSE_BYTES, SizeLimitedInputStream.maxOcsResponseBytes());
        System.setProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY, "not-a-number");
        assertEquals(SizeLimitedInputStream.DEFAULT_MAX_OCS_RESPONSE_BYTES, SizeLimitedInputStream.maxOcsResponseBytes());
        System.setProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY, "-5");
        assertEquals(SizeLimitedInputStream.DEFAULT_MAX_OCS_RESPONSE_BYTES, SizeLimitedInputStream.maxOcsResponseBytes());
        System.setProperty(SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY, "1000");
        assertEquals(1000, SizeLimitedInputStream.maxOcsResponseBytes());
    }

    @Test
    public void sizeLimitedInputStreamFailsInsteadOfTruncating() throws IOException {
        byte[] data = new byte[100];
        try (InputStream in = new SizeLimitedInputStream(new ByteArrayInputStream(data), 100)) {
            assertEquals(100, in.read(new byte[200], 0, 200));
            assertEquals(-1, in.read());
        }
        try (InputStream in = new SizeLimitedInputStream(new ByteArrayInputStream(data), 99)) {
            in.read(new byte[200], 0, 200);
            fail("reading past the limit must fail");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("99"));
        }
    }
}
