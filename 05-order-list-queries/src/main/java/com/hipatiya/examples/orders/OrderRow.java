package com.hipatiya.examples.orders;

/** One line of the order list on the screen. */
public record OrderRow(Long id, String customer, long total) {}
