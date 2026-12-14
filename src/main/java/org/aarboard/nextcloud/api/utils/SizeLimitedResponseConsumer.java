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

import java.io.IOException;
import org.apache.http.ContentTooLongException;
import org.apache.http.HttpEntity;
import org.apache.http.HttpResponse;
import org.apache.http.entity.ContentType;
import org.apache.http.nio.ContentDecoder;
import org.apache.http.nio.IOControl;
import org.apache.http.nio.entity.ContentBufferEntity;
import org.apache.http.nio.protocol.AbstractAsyncResponseConsumer;
import org.apache.http.nio.util.HeapByteBufferAllocator;
import org.apache.http.nio.util.SimpleInputBuffer;
import org.apache.http.protocol.HttpContext;

/**
 * Buffers an HTTP response in memory like HttpAsyncClient's
 * {@code BasicAsyncResponseConsumer}, but fails with a
 * {@link ContentTooLongException} as soon as the body exceeds a maximum size,
 * while it is still being received. The default consumer buffers bodies of
 * any size before the caller sees them, so a malicious or broken server could
 * otherwise exhaust the client's memory.
 *
 * @author a.schild
 */
final class SizeLimitedResponseConsumer extends AbstractAsyncResponseConsumer<HttpResponse> {

    private static final int DEFAULT_BUFFER_SIZE = 4096;

    private final long maxBytes;
    private volatile HttpResponse response;
    private volatile SimpleInputBuffer buffer;
    private long received;

    SizeLimitedResponseConsumer(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    @Override
    protected void onResponseReceived(HttpResponse response) {
        this.response = response;
    }

    @Override
    protected void onEntityEnclosed(HttpEntity entity, ContentType contentType) throws IOException {
        long length = entity.getContentLength();
        if (length > maxBytes) {
            throw tooLong();
        }
        int initial = length > 0 ? (int) Math.min(length, Integer.MAX_VALUE) : DEFAULT_BUFFER_SIZE;
        this.buffer = new SimpleInputBuffer(initial, HeapByteBufferAllocator.INSTANCE);
        this.response.setEntity(new ContentBufferEntity(entity, this.buffer));
    }

    @Override
    protected void onContentReceived(ContentDecoder decoder, IOControl ioControl) throws IOException {
        int n = this.buffer.consumeContent(decoder);
        if (n > 0) {
            received += n;
            if (received > maxBytes) {
                throw tooLong();
            }
        }
    }

    @Override
    protected HttpResponse buildResult(HttpContext context) {
        return this.response;
    }

    @Override
    protected void releaseResources() {
        this.response = null;
        this.buffer = null;
    }

    private ContentTooLongException tooLong() {
        return new ContentTooLongException("Server response exceeds the limit of " + maxBytes
                + " bytes (system property " + SizeLimitedInputStream.MAX_OCS_RESPONSE_BYTES_PROPERTY + ")");
    }
}
