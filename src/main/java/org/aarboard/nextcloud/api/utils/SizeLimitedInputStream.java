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

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * An input stream that fails with an {@link IOException} as soon as more than
 * a given number of bytes is read, instead of silently truncating the data.
 * Used for server responses that are parsed in memory, so a malicious or
 * broken server cannot exhaust the client's memory with an endless response.
 *
 * @author a.schild
 */
public final class SizeLimitedInputStream extends FilterInputStream {

    /**
     * System property to change the maximum size of an OCS API response, in
     * bytes (default {@value #DEFAULT_MAX_OCS_RESPONSE_BYTES}).
     */
    public static final String MAX_OCS_RESPONSE_BYTES_PROPERTY = "nextcloud.api.maxResponseBytes";

    /** Default maximum size of an OCS API response: 64 MiB. */
    public static final long DEFAULT_MAX_OCS_RESPONSE_BYTES = 64L * 1024 * 1024;

    private final long maxBytes;
    private long count;
    private long mark;

    /**
     * @param in       the stream to read from
     * @param maxBytes the most bytes that may be read
     */
    public SizeLimitedInputStream(InputStream in, long maxBytes) {
        super(in);
        this.maxBytes = maxBytes;
    }

    /**
     * @return the configured maximum size of an OCS API response
     */
    public static long maxOcsResponseBytes() {
        String value = System.getProperty(MAX_OCS_RESPONSE_BYTES_PROPERTY);
        if (value != null) {
            try {
                long parsed = Long.parseLong(value.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException e) {
                // fall through to the default
            }
        }
        return DEFAULT_MAX_OCS_RESPONSE_BYTES;
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b >= 0) {
            count(1);
        }
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int n = super.read(buffer, offset, length);
        if (n > 0) {
            count(n);
        }
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        long skipped = super.skip(n);
        if (skipped > 0) {
            count(skipped);
        }
        return skipped;
    }

    @Override
    public synchronized void mark(int readlimit) {
        super.mark(readlimit);
        mark = count;
    }

    @Override
    public synchronized void reset() throws IOException {
        super.reset();
        count = mark;
    }

    private void count(long n) throws IOException {
        count += n;
        if (count > maxBytes) {
            throw new IOException("Server response exceeds the limit of " + maxBytes + " bytes");
        }
    }
}
