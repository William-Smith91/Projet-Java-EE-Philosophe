package com.example.philosopher_service;

/** Transfert d'un jeton. seq croît à chaque transfert : un doublon (même seq) est ignoré. */
public record TokenTransfer(int fork, long seq, int from, long clock) {
}
