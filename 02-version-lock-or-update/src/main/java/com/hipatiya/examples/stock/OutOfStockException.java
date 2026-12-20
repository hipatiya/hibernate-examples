package com.hipatiya.examples.stock;

public class OutOfStockException extends RuntimeException {

  public OutOfStockException() {
    super("out of stock");
  }
}
