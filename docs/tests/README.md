# Tests essentiels du projet

Ce document regroupe, partie par partie, les tests qui démontrent les propriétés importantes du projet. Il ne reprend pas tous les tests, seulement ceux qui suffisent à justifier chaque résultat. La liste complète et l'analyse se trouvent dans [`PARTIE4_TESTS.md`](../PARTIE4_TESTS.md). Une version imprimable est disponible dans [`fiche_tests_essentiels.pdf`](fiche_tests_essentiels.pdf).

## Résultats d'ensemble

| Service | Tests exécutés | Échecs | Durée |
|---|---|---|---|
| Partie 3.3, protocole par jetons | 109 | 0 | 54,8 s |
| Partie 3.4, verrous ZooKeeper | 8 | 0 | 17,9 s |
| Partie 5, Master et Workers | 24 | 0 | 41,1 s |

Exécution du 5 décembre 2026, sous Windows, avec Java 21 et Spring Boot 4.1.2.

## Partie 1 : philosophes gâtés

Aucune ressource n'est partagée : il n'y a pas de propriété de concurrence à tester. La vérification est manuelle. Avec plusieurs philosophes lancés, le moniteur affiche le cycle HUNGRY, EATING, DONE, et l'horloge logique de chaque philosophe augmente de 1 à chaque événement.

## Partie 2 : failles du superviseur naïf

Fichier : `supervisor_service2/src/test/java/com/example/supervisor_service/ForkTableTest.java`. Ces tests réussissent quand la faille apparaît : ils démontrent un défaut, ils ne valident pas un comportement correct.

| Test | Scénario | Résultat attendu |
|---|---|---|
| `faille_laMemeFourchetteEstAttribueeAPlusieursPhilosophes` | 8 threads demandent la fourchette 0 au même instant, avec 20 ms entre la vérification et l'écriture | Plusieurs demandes sont accordées : course critique |
| `faille_nImporteQuiPeutLibererLaFourchetteDunAutre` | Un philosophe prend la fourchette 0, un autre la libère | La fourchette redevient libre alors que son détenteur croit la tenir |
| `faille_interblocageQuandChacunTientSaPremiereFourchette` | Les 5 philosophes prennent leur première fourchette, puis demandent la seconde pendant 500 ms | Aucun ne mange : interblocage |

Commande : `cd supervisor_service2; .\mvnw test`. Ces tests n'ont pas été relancés lors de la campagne du 5 décembre.

## Parties 3.1 et 3.2 : section critique

Le superviseur qui accorde les deux fourchettes d'un coup n'est pas dans le dépôt. Aucun test n'est disponible pour ces parties.

## Partie 3.3 : protocole par jetons

Dossier : `philosopher_supervised_service_p3_jeton/src/test/java/com/example/philosopher_service/`

| Test | Type | Ce qui est vérifié |
|---|---|---|
| `TokenNodeProtocolTest.leJetonVaALaDemandeLaPlusAncienne` | Unitaire (Mockito) | Parmi deux demandes en attente, horodatées 9 et 5, le jeton part vers celle horodatée 5 |
| `TokenNodeTest.unPhilosopheQuiMangeNeCedeRien` | Unitaire (Mockito) | Un philosophe qui mange ne cède aucun jeton, même face à une demande prioritaire |
| `TokenNodeSimultaneousRequestsTest.desDemandesSimultaneesNeDonnentLeJetonQuAUnSeulPhilosophe` | Concurrence, répété 20 fois | 40 demandes simultanées sur un même nœud : le jeton part une seule fois |
| `TokenNodeSimultaneousRequestsTest.desDoublonsSimultanesDUnJetonNeSontComptesQuUneFois` | Concurrence, répété 20 fois | Le même jeton livré 40 fois au même instant n'est compté qu'une fois |
| `TokenNodeConcurrencyTest.avecPertesEtDoublonsDeMessages` | Concurrence et résilience | 5 nœuds, 25 repas chacun, 30 % de messages perdus et 30 % de doublons : aucune violation, tous terminent |
| `HttpPeerNetworkResilienceTest.unJetonVersUnPairIndisponibleEstReessayeJusquALaLivraison` | Résilience | Un pair arrêté pendant 1 s reçoit le jeton exactement une fois à son retour |
| `HttpPeerNetworkResilienceTest.unPairLentProvoqueUnDoublonDeJeton` | Résilience | Un pair qui répond après 2,5 s reçoit le jeton deux fois, d'où le besoin des numéros de transfert |
| `PhilosophersIntegrationTest.cinqMicroservicesSeCoordonnentParHttpSansViolation` | Intégration | 5 vrais microservices Spring Boot en HTTP pendant 8 s : aucune violation, au moins 5 repas chacun, horloges strictement croissantes |
| `PhilosophersIntegrationTest.unPhilosopheIndisponibleBloqueSesVoisinsPuisLaRetransmissionRetablitLeSysteme` | Intégration et résilience | Sans le philosophe 4, le philosophe 3 ne mange pas. Au démarrage du 4, les 5 mangent de nouveau |

Commande : `.\mvnw test "-Dtest=*Test*,!TokenNodeTest#unTransfertEnDoublonEstIgnore"`. Le test exclu a un scénario mal construit, expliqué dans `PARTIE4_TESTS.md`.

**Scénario manuel.** Fermer la fenêtre d'un philosophe pendant son repas : ses deux voisins restent bloqués. Le jeton qu'il détenait a disparu avec lui.

## Partie 3.4 : verrous ZooKeeper

Dossier : `philosopher_zk_service/src/test/java/com/example/philosopher_zk/`. Les tests démarrent leur propre serveur ZooKeeper en mémoire.

| Test | Type | Ce qui est vérifié |
|---|---|---|
| `ForkLockManagerTest.deuxVoisinsNeMangentPasEnMemeTemps` | Unitaire | Le philosophe 1 reste bloqué tant que le philosophe 0 tient la fourchette 1, puis mange |
| `ForkLockManagerTest.laPanneDUnPhilosopheLibereSesFourchettes` | Résilience | Le client du philosophe 0 est fermé en plein repas : le philosophe 1 obtient les fourchettes |
| `ForkLockConcurrencyTest.aucuneFourchetteNEstPartageeEtToutLeMondeMange` | Concurrence | 5 clients ZooKeeper, 20 repas chacun : aucun conflit, aucun interblocage |
| `ForkLockResilienceTest.uneCoupureDeZooKeeperInvalideLeRepasPuisLePhilosopheRepart` | Résilience | ZooKeeper arrêté pendant un repas : le philosophe sait qu'il a perdu l'exclusivité, puis remange au retour du serveur |

Commande : `cd philosopher_zk_service; .\mvnw test`

**Scénario manuel.** Fermer la fenêtre du philosophe 2 pendant son repas : ses voisins 1 et 3 continuent de manger, car ZooKeeper libère ses verrous à l'expiration de sa session.

## Partie 5 : Master et Workers

Dossier : `philosopher_graph_service/src/test/java/com/example/graph/`

| Test | Type | Ce qui est vérifié |
|---|---|---|
| `VertexPartitionerTest.uneAreteDeCoupeEstEnvoyeeAuxDeuxPartitionsMaisCompteeUneFoisParExtremite` | Unitaire | Une arête entre deux partitions est envoyée aux deux, sans double comptage |
| `VertexPartitionerTest.lesDegresDistribuesEgalentLesDegresSequentiels` | Unitaire, 5 cas | Résultat identique au calcul séquentiel pour 1, 2, 3, 8 et 64 partitions |
| `TaskSchedulerTest.unWorkerLentEstDoubleEtSonResultatTardifIgnore` | Résilience | Une tâche bloquée 3 s est doublée sur un autre Worker, et le calcul finit sans l'attendre |
| `TaskSchedulerTest.unResultatEnDoubleNEstRetenuQuUneFois` | Concurrence | Des copies de tâches ne produisent aucun double comptage |
| `MasterWorkerIntegrationTest.unWorkerArreteNEmpechePasUnResultatExact` | Intégration et panne | 1 Master et 3 Workers réels, dont un qui répond 503 : résultat exact |
| `MasterWorkerIntegrationTest.desErreursAleatoiresSontRattrapees` | Intégration et panne | 30 % des tâches échouent aléatoirement : résultat exact |
| `MasterWorkerIntegrationTest.lAccessibiliteDistribueeCorrespondAuParcoursSequentiel` | Intégration | Accessibilité distribuée identique au parcours séquentiel sur 39 cibles, dont 23 accessibles |

Commande : `cd philosopher_graph_service; .\mvnw test`

## Partie 6 : déploiement

1. **Intégration continue.** Le workflow `.github/workflows/ci.yml` relance automatiquement les tests des services à chaque push sur `Florian`, avec un vrai Kafka. Le résultat est visible dans l'onglet Actions du dépôt.
2. **Docker Compose.** Pile complète démarrée : les 11 cibles Prometheus sont `UP`, le moniteur montre les 5 philosophes, et le calcul des degrés sur un million d'arêtes renvoie `verified: true`.
3. **Kubernetes.** Les 14 pods ont démarré sans redémarrage, et le même calcul renvoie le même résultat qu'en local.
4. **Scénarios de panne à jouer sur Kubernetes.** Supprimer le pod `zk-philosopher-2`, puis mettre ZooKeeper à 0 réplique. Les commandes sont dans [`deploy/README.md`](../../deploy/README.md).
