package com.example.philosopher_service;

/**
 * Envoi de messages aux autres philosophes.
 *
 * Contrat : chaque méthode NE BLOQUE PAS et n'appelle jamais le nœud destinataire de façon
 * synchrone (le nœud les appelle en tenant son verrou).
 */
public interface PeerNetwork {

    /** Nombre de philosophes (= nombre de fourchettes). */
    int size();

    /** Une seule tentative : la perte est acceptable, le nœud rediffuse sa demande. */
    void sendRequest(int to, TokenRequest request);

    /** Doit finir par arriver : réessayé jusqu'au succès (un jeton perdu serait une fourchette perdue). */
    void sendToken(int to, TokenTransfer transfer);

    void sendRelease(int to, ReleaseNotice notice);
}
