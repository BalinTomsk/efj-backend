package com.fishfind.docapi.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Makes {@code server.compression.min-response-size} work for JSON (1.76.0). Spring flushes every JSON body it has
 * written, and a flush commits the response before its length is known; Tomcat then cannot compare the length with the
 * minimum and gzips even a 90-byte answer. This filter ignores the flush. Tomcat keeps the first 8 KB of an answer in
 * its own buffer: an answer that fits there gets a {@code Content-Length} when the request ends, a longer one fills
 * the buffer and goes out (gzipped, when the caller asked) as it is written. No body is copied.
 *
 * <p>An answer that must reach the caller before it is complete (server-sent events) would need an exception here.
 */
@Component
public class HoldFlushFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(request, new HeldResponse(response));
    }

    private static final class HeldResponse extends HttpServletResponseWrapper {

        private ServletOutputStream body;

        HeldResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (body == null) {
                body = new HeldOutputStream(super.getOutputStream());
            }
            return body;
        }

        @Override
        public void flushBuffer() {
            // The container sends the rest when the request ends.
        }
    }

    private static final class HeldOutputStream extends ServletOutputStream {

        private final ServletOutputStream target;

        HeldOutputStream(ServletOutputStream target) {
            this.target = target;
        }

        @Override
        public void write(int b) throws IOException {
            target.write(b);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            target.write(bytes, offset, length);
        }

        @Override
        public void flush() {
            // See HeldResponse#flushBuffer.
        }

        @Override
        public void close() throws IOException {
            target.close();
        }

        @Override
        public boolean isReady() {
            return target.isReady();
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            target.setWriteListener(listener);
        }
    }
}
