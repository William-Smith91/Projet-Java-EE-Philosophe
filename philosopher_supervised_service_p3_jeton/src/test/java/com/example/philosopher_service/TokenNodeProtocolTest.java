package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Partie 4.1 : tests unitaires complémentaires de TokenNode (JUnit 5 + Mockito).
 * Le réseau est un mock : on vérifie uniquement les messages que le nœud décide d'envoyer.
 */
class TokenNodeProtocolTest {

    private PeerNetwork network;

    @BeforeEach
    void setUp() {
        network = mock(PeerNetwork.class);
        when(network.size()).thenReturn(5);
    }

    private TokenNode node(int index) {
        return new TokenNode(index, index, (index + 1) % 5, network, 1000);
    }

    // ---- Demandes horodatées ----

    @Test
    void uneDemandeEstDiffuseeATousLesAutresAvecSonHorodatage() {
        TokenNode node = node(2);
        long ts = node.becomeHungry();

        ArgumentCaptor<TokenRequest> sent = ArgumentCaptor.forClass(TokenRequest.class);
        verify(network, times(4)).sendRequest(anyInt(), sent.capture());
        verify(network, never()).sendRequest(eq(2), any());               // pas à lui-même
        assertThat(sent.getAllValues()).allSatisfy(r -> {
            assertThat(r.from()).isEqualTo(2);
            assertThat(r.ts()).isEqualTo(ts);
            assertThat(r.firstFork()).isEqualTo(2);
            assertThat(r.secondFork()).isEqualTo(3);
        });
    }

    @Test
    void deuxDemandesSuccessivesOntDesHorodatagesCroissants() {
        TokenNode node = node(0);
        long first = node.becomeHungry();
        node.onToken(new TokenTransfer(1, 1, 1, 3));                      // il mange
        node.releaseForks();
        long second = node.becomeHungry();
        assertThat(second).isGreaterThan(first);
    }

    @Test
    void leJetonVaALaDemandeLaPlusAncienne() {
        TokenNode node = node(1);                                         // fourchettes 1 et 2, détient le jeton 1
        node.becomeHungry();                                              // sa demande (horloge 1) est prioritaire
        node.onRequest(new TokenRequest(3, 9, 1, 4));                     // demande récente
        node.onRequest(new TokenRequest(0, 5, 0, 1));                     // demande plus ancienne
        verify(network, never()).sendToken(anyInt(), any());              // il garde le jeton tant qu'il a priorité

        node.onToken(new TokenTransfer(2, 1, 2, 12));                     // reçoit le jeton 2 : il mange
        node.releaseForks();

        verify(network).sendToken(eq(0), argThat(t -> t.fork() == 1));   // horodatage 5 avant 9
        verify(network, never()).sendToken(eq(3), any());
    }

    @Test
    void uneDemandePlusAncienneQueCelleDejaConnueNeLaRemplacePas() {
        TokenNode node = node(1);
        node.becomeHungry();                                              // garde le jeton 1
        node.onRequest(new TokenRequest(0, 8, 0, 1));
        node.onRequest(new TokenRequest(0, 4, 0, 1));                     // message en retard (ancienne demande)
        node.onToken(new TokenTransfer(2, 1, 2, 12));
        node.releaseForks();

        ArgumentCaptor<TokenTransfer> sent = ArgumentCaptor.forClass(TokenTransfer.class);
        verify(network).sendToken(eq(0), sent.capture());
        assertThat(sent.getValue().fork()).isEqualTo(1);
        assertThat(node.snapshot().pendingRequests()).isEqualTo(1);       // une seule demande mémorisée pour 0
    }

    // ---- Attribution et libération ----

    @Test
    void laFinDuRepasEstAnnonceeATousLesAutres() {
        TokenNode node = node(0);
        long ts = node.becomeHungry();
        node.onToken(new TokenTransfer(1, 1, 1, 5));
        node.releaseForks();

        ArgumentCaptor<ReleaseNotice> sent = ArgumentCaptor.forClass(ReleaseNotice.class);
        verify(network, times(4)).sendRelease(anyInt(), sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(r -> {
            assertThat(r.from()).isZero();
            assertThat(r.ts()).isEqualTo(ts);
        });
        assertThat(node.snapshot().state()).isEqualTo("THINKING");
        assertThat(node.snapshot().heldForks()).containsExactly(0, 1);     // personne ne les demandait : il les garde
    }

    @Test
    void lAvisDeFinEffaceLaDemandeMemorisee() {
        TokenNode node = node(1);
        node.becomeHungry();
        node.onRequest(new TokenRequest(0, 8, 0, 1));
        assertThat(node.snapshot().pendingRequests()).isEqualTo(1);

        node.onRelease(new ReleaseNotice(0, 8, 20));
        assertThat(node.snapshot().pendingRequests()).isZero();
    }

    @Test
    void lesNumerosDeTransfertDUnJetonCroissent() {
        TokenNode node = node(1);
        node.onRequest(new TokenRequest(0, 5, 0, 1));                     // transfert n°1 du jeton 1
        node.onRelease(new ReleaseNotice(0, 5, 10));
        node.onToken(new TokenTransfer(1, 2, 0, 11));                     // revient avec le n°2
        node.onRequest(new TokenRequest(2, 12, 1, 2));                    // repart : n°3

        ArgumentCaptor<TokenTransfer> sent = ArgumentCaptor.forClass(TokenTransfer.class);
        verify(network, times(2)).sendToken(anyInt(), sent.capture());
        assertThat(sent.getAllValues()).extracting(TokenTransfer::seq).containsExactly(1L, 3L);
    }

    // ---- Traitement des erreurs ----

    @Test
    void avoirFaimDeuxFoisEstRefuse() {
        TokenNode node = node(0);
        node.becomeHungry();
        assertThatThrownBy(node::becomeHungry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rendreSesFourchettesSansMangerEstRefuse() {
        TokenNode node = node(0);
        assertThatThrownBy(node::releaseForks).isInstanceOf(IllegalStateException.class);
        node.becomeHungry();
        assertThatThrownBy(node::releaseForks).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void attendreSansAvoirFaimEstRefuse() {
        TokenNode node = node(0);
        assertThatThrownBy(node::awaitForks).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void lesMessagesInvalidesSontIgnores() {
        TokenNode node = node(1);
        node.onRequest(new TokenRequest(7, 3, 1, 2));                     // identifiant hors bornes
        node.onRequest(new TokenRequest(-1, 3, 1, 2));
        node.onRequest(new TokenRequest(1, 3, 1, 2));                     // sa propre demande, renvoyée par erreur
        node.onToken(new TokenTransfer(9, 1, 0, 1));                      // fourchette inexistante
        node.onRelease(new ReleaseNotice(42, 1, 1));

        verify(network, never()).sendToken(anyInt(), any());
        assertThat(node.snapshot().heldForks()).containsExactly(1);
        assertThat(node.snapshot().pendingRequests()).isZero();
    }

    @Test
    void unJetonRecuSansAvoirFaimEstGardeOuTransmis() {
        TokenNode node = node(1);                                         // pense
        node.onToken(new TokenTransfer(3, 1, 3, 4));                      // jeton qu'il n'a pas demandé
        assertThat(node.snapshot().heldForks()).containsExactly(1, 3);
        assertThat(node.snapshot().state()).isEqualTo("THINKING");

        node.onRequest(new TokenRequest(2, 9, 2, 3));                     // quelqu'un le demande : il le cède
        verify(network).sendToken(eq(2), argThat(t -> t.fork() == 3));
    }
}
