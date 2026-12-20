package com.hipatiya.examples.crud;

/** The fields the edit form sends. It has no description. */
public record ProductForm(String name, long price, long discount) {}
