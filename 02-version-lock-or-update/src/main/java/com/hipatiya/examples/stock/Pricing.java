package com.hipatiya.examples.stock;

/** Work that happens between reading the product and writing the new stock: campaigns, tax, shipping. */
@FunctionalInterface
public interface Pricing {

  void quote(Long productId, int quantity);
}
