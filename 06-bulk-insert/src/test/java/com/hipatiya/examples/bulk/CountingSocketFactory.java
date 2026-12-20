package com.hipatiya.examples.bulk;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.SocketFactory;

/**
 * Gives the PostgreSQL driver a socket that counts round trips: every time the driver has sent something and then waits
 * for an answer. Public, with a public constructor, because the driver creates it by name.
 */
public class CountingSocketFactory extends SocketFactory {

  static final AtomicInteger ROUND_TRIPS = new AtomicInteger();

  @Override
  public Socket createSocket() {
    return new Socket() {
      private volatile boolean sent;

      @Override
      public OutputStream getOutputStream() throws IOException {
        return new FilterOutputStream(super.getOutputStream()) {
          @Override
          public void write(byte[] bytes, int offset, int length) throws IOException {
            sent = true;
            out.write(bytes, offset, length);
          }

          @Override
          public void write(int b) throws IOException {
            sent = true;
            out.write(b);
          }
        };
      }

      @Override
      public InputStream getInputStream() throws IOException {
        return new FilterInputStream(super.getInputStream()) {
          @Override
          public int read(byte[] bytes, int offset, int length) throws IOException {
            count();
            return in.read(bytes, offset, length);
          }

          @Override
          public int read() throws IOException {
            count();
            return in.read();
          }
        };
      }

      private void count() {
        if (sent) {
          sent = false;
          ROUND_TRIPS.incrementAndGet();
        }
      }
    };
  }

  @Override
  public Socket createSocket(String host, int port) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(InetAddress host, int port) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
    throw new UnsupportedOperationException();
  }
}
