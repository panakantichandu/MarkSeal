package com.markseal.merkle;

/** Position of a stored node: {@code (level, index)}; level 0 holds the leaves. */
public record NodeRef(int level, int index) {
}
