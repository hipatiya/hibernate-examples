package com.hipatiya.examples.crud;

/** What a list or a page shows. Hibernate does not watch it. */
public record ProductRow(Long id, String name, long price) {}
