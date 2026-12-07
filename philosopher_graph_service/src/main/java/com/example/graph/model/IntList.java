package com.example.graph.model;

import java.util.Arrays;

/** Liste d'entiers extensible, sans boxing. */
public final class IntList {

    private int[] data = new int[16];
    private int size;

    public void add(int value) {
        if (size == data.length) {
            data = Arrays.copyOf(data, data.length * 2);
        }
        data[size++] = value;
    }

    public int size() {
        return size;
    }

    public int[] toArray() {
        return Arrays.copyOf(data, size);
    }
}
