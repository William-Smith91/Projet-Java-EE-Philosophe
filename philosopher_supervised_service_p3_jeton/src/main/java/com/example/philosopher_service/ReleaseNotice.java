package com.example.philosopher_service;

/** « Ma demande d'horodatage ts est terminée : vous pouvez l'oublier. » */
public record ReleaseNotice(int from, long ts, long clock) {
}
