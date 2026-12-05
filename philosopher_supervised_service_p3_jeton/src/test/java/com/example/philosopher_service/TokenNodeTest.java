package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TokenNodeTest {

    private PeerNetwork network;

    @BeforeEach
    void setUp() {
        network = mock(PeerNetwork.class);
        when(network.size()).thenReturn(5);
    }

    /** Le philosophe i utilise les fourchettes i et (i+1) mod 5. */
    private TokenNode node(int index) {
        return new TokenNode(index, index, (index + 1) % 5, network, 1000);
    }

    @Test
    void unPhilosopheQuiPenseCedeSonJetonAUneDemande() {
        TokenNode node = node(1);                               // détient le jeton 1
        node.onRequest(new TokenRequest(0, 5, 0, 1));           // le philosophe 0 veut les fourchettes 0 et 1

        ArgumentCaptor<TokenTransfer> sent = ArgumentCaptor.forClass(TokenTransfer.class);
        verify(network).sendToken(eq(0), sent.capture());
        assertThat(sent.getValue().fork()).isEqualTo(1);
        assertThat(sent.getValue().seq()).isEqualTo(1);
        assertThat(node.snapshot().heldForks()).doesNotContain(1);
    }

    @Test
    void unPhilosopheAffameMoinsPrioritaireCedeSonJeton() {
        TokenNode node = node(1);
        node.becomeHungry();                                    // sa demande : horloge 1
        node.onRequest(new TokenRequest(0, 1, 0, 1));           // même horloge, identifiant 0 < 1 : 0 est prioritaire
        verify(network).sendToken(eq(0), any());
    }

    @Test
    void unPhilosopheAffamePrioritaireGardeSonJeton() {
        TokenNode node = node(1);
        node.becomeHungry();                                    // horloge 1
        node.onRequest(new TokenRequest(0, 5, 0, 1));           // demande plus récente : moins prioritaire
        verify(network, never()).sendToken(anyInt(), any());
        assertThat(node.snapshot().heldForks()).contains(1);
    }

    @Test
    void unPhilosopheQuiMangeNeCedeRien() throws Exception {
        TokenNode node = node(0);                               // forks 0 et 1, détient le jeton 0
        node.becomeHungry();
        node.onToken(new TokenTransfer(1, 1, 1, 3));            // reçoit le jeton 1 : il mange
        assertThat(node.snapshot().state()).isEqualTo("EATING");

        node.onRequest(new TokenRequest(4, 0, 4, 0));           // réclame le jeton 0, avec une priorité supérieure
        verify(network, never()).sendToken(anyInt(), any());
    }

    @Test
    void ilMangeDesQuIlDetientLesDeuxJetonsPuisLesCedeALaFin() {
        TokenNode node = node(0);
        node.becomeHungry();
        assertThat(node.snapshot().state()).isEqualTo("HUNGRY");
        node.onToken(new TokenTransfer(1, 1, 1, 3));
        assertThat(node.snapshot().state()).isEqualTo("EATING");

        node.onRequest(new TokenRequest(4, 9, 4, 0));           // en attente pendant le repas
        node.releaseForks();

        assertThat(node.snapshot().state()).isEqualTo("THINKING");
        verify(network).sendToken(eq(4), any());                // le jeton 0 part vers le demandeur
    }

    @Test
    void unTransfertEnDoublonEstIgnore() {
        TokenNode node = node(1);
        node.onRequest(new TokenRequest(0, 5, 0, 1));           // cède le jeton 1 (transfert numéro 1)

        node.onToken(new TokenTransfer(1, 1, 0, 9));            // rejeu du même numéro de transfert
        assertThat(node.snapshot().heldForks()).doesNotContain(1);

        node.onToken(new TokenTransfer(1, 2, 0, 10));           // transfert suivant : accepté
        assertThat(node.snapshot().heldForks()).contains(1);
    }

    @Test
    void uneDemandeDejaTermineeEstIgnoree() {
        TokenNode node = node(1);
        node.onRelease(new ReleaseNotice(0, 5, 6));             // la demande 5 du philosophe 0 est finie
        node.onRequest(new TokenRequest(0, 5, 0, 1));           // sa demande arrive en retard
        verify(network, never()).sendToken(anyInt(), any());
    }

    @Test
    void lHorlogeDeLamportSuitLesMessagesRecus() {
        TokenNode node = node(1);
        node.onRequest(new TokenRequest(0, 100, 0, 1));
        assertThat(node.snapshot().clock()).isGreaterThan(100);
    }
}
