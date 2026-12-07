# Partie 4 : stratégie de tests

## En bref

Un programme distribué peut sembler marcher pendant une démonstration et échouer une fois sur mille, quand deux messages se croisent au mauvais moment. Les tests automatiques servent à provoquer ces situations rares, volontairement et des milliers de fois, puis à vérifier qu'aucune règle n'est violée. La règle la plus importante : une fourchette n'est jamais tenue par deux philosophes à la fois.

On a écrit cinq familles de tests, de la plus petite échelle à la plus grande.

| Famille | Question posée | Image |
|---|---|---|
| Tests unitaires | Une pièce isolée fait-elle exactement ce qu'on attend ? | Tester un moteur sur un banc, hors de la voiture |
| Tests d'intégration | Les pièces assemblées fonctionnent-elles ensemble ? | Faire rouler la voiture entière |
| Tests de concurrence | Que se passe-t-il quand tout arrive en même temps ? | 40 personnes qui poussent la même porte au même instant |
| Tests de résilience | Que se passe-t-il quand quelque chose tombe en panne ? | Couper le courant en pleine marche |
| Analyse | Qu'est-ce que les tests prouvent vraiment, et qu'est-ce qu'ils ne peuvent pas prouver ? | Le rapport de l'inspecteur |

**Résultat :** 109 tests pour le protocole par jetons (3.3) et 8 pour ZooKeeper (3.4), tous au vert.

**Lien avec l'outillage du sujet.** JUnit 5 lance les tests et Mockito fabrique de faux objets, par exemple un faux réseau qui enregistre les messages au lieu de les envoyer. Les outils de test de Spring Boot permettent de démarrer cinq vrais philosophes dans un seul programme de test.

---

Les tests portent sur le protocole distribué par jetons (3.3, `philosopher_supervised_service_p3_jeton`) et, en complément, sur la solution ZooKeeper (3.4, `philosopher_zk_service`).
Outils : JUnit 5, Mockito, AssertJ, `SpringApplicationBuilder` (plusieurs microservices Spring Boot dans une JVM), serveur HTTP du JDK, `curator-test` (ZooKeeper embarqué).

## 1. Tests unitaires (JUnit 5 et Mockito)

Le nœud `TokenNode` est testé seul, avec le réseau remplacé par un mock Mockito de `PeerNetwork`. On vérifie uniquement les messages que le nœud décide d'envoyer.

| Fichier | Ce qui est vérifié |
|---|---|
| `TokenNodeTest` (existant, 8 tests) | Cession du jeton par un philosophe qui pense, priorité (horodatage, identifiant), refus de céder pendant le repas, ignorance des demandes déjà terminées, horloge de Lamport |
| `TokenNodeProtocolTest` (nouveau, 12 tests) | Demandes horodatées : diffusion aux N-1 autres, horodatages croissants, priorité à la demande la plus ancienne, message en retard ignoré. Jetons : numéros de transfert croissants, jeton non demandé conservé puis transmis. Libération : avis de fin envoyé à tous, demande effacée à réception de l'avis. Erreurs : transitions d'état interdites (`IllegalStateException`), identifiants et fourchettes hors bornes ignorés |
| `ForkLockManagerTest` (3.4, 5 tests) | Ordre croissant de prise des verrous, voisins exclus, non-voisins simultanés, libération après panne d'un client |

## 2. Tests d'intégration

`PhilosophersIntegrationTest` démarre cinq vrais microservices philosophes : cinq contextes Spring Boot et cinq serveurs Tomcat sur des ports libres. Ils communiquent par HTTP avec le vrai `HttpPeerNetwork` et le vrai `ProtocolController`. Seul Kafka est remplacé par un `KafkaTemplate` factice, qui enregistre les événements au lieu de les publier.

| Test | Ce qui est vérifié |
|---|---|
| `cinqMicroservicesSeCoordonnentParHttpSansViolation` | Pendant 8 s : aucune paire de voisins ne mange en même temps, chaque philosophe mange au moins 5 fois, l'horloge logique de chaque philosophe est strictement croissante dans ses événements |
| `unPhilosopheIndisponibleBloqueSesVoisinsPuisLaRetransmissionRetablitLeSysteme` | Sans le philosophe 4, le philosophe 3 ne mange jamais (le jeton 4 est chez l'absent). Dès que le 4 démarre, les demandes rediffusées l'atteignent et les 5 philosophes mangent de nouveau, sans violation |

Méthode d'observation : un thread lit l'état des nœuds en continu. Quand deux voisins semblent manger ensemble, il relit i, puis j, puis i en moins de 5 ms. Comme un philosophe pense au moins 10 ms entre deux repas, deux lectures « EATING » de i encadrant celle de j prouvent un repas simultané. Cela écarte les faux positifs dus au passage d'un jeton entre deux lectures.

## 3. Tests de concurrence

| Fichier | Ce qui est vérifié |
|---|---|
| `TokenNodeConcurrencyTest` (existant, 2 tests) | 5 nœuds, 25 repas chacun, réseau en mémoire désordonné, avec 30 % de pertes et 30 % de doublons. Compteur exact d'utilisateurs par fourchette, toujours inférieur ou égal à 1 |
| `TokenNodeSimultaneousRequestsTest` (nouveau, 4 tests répétés 20 fois) | 40 threads libérés au même instant sur un même nœud : 40 demandes simultanées donnent le jeton à un seul philosophe ; un philosophe prioritaire garde son jeton puis le cède au plus ancien ; 40 doublons simultanés d'un jeton ne comptent qu'une fois ; avec jetons et demandes mélangés, chaque jeton existe en un seul exemplaire |
| `ForkLockConcurrencyTest` (3.4, 1 test) | 5 clients ZooKeeper, 20 repas chacun, aucun conflit, tous terminent |

## 4. Tests de résilience

| Fichier | Panne simulée | Comportement vérifié |
|---|---|---|
| `HttpPeerNetworkResilienceTest` | Pair arrêté | L'envoi d'une demande ne bloque pas (moins de 200 ms) ; la demande est perdue, et c'est `TokenNode` qui la rediffuse |
| | Pair qui répond 500 à une demande | Une seule tentative |
| | Pair arrêté 1 s pendant l'envoi d'un jeton | Le jeton est réessayé, puis livré exactement une fois au retour du pair, avec tous ses paramètres |
| | Pair qui répond après 2,5 s (délai de lecture : 2 s) | Le jeton est renvoyé, donc reçu deux fois. Le numéro de transfert permet d'ignorer le doublon |
| | Pair qui répond 500 à un avis de fin | Abandon après exactement 5 essais |
| `PhilosophersIntegrationTest` | Microservice absent au démarrage | Blocage localisé, puis rétablissement par retransmission |
| `TokenNodeConcurrencyTest` | Pertes et doublons de messages | Exclusion mutuelle et progression maintenues |
| `ForkLockResilienceTest` (3.4) | ZooKeeper arrêté pendant un repas | Le philosophe détecte la perte de garantie (`isLockValid` faux, `lostLocks` égal à 1), puis remange après le retour de ZooKeeper |
| | ZooKeeper arrêté pendant qu'un philosophe attend | L'attente aboutit après la reprise |

## 5. Analyse des résultats

### Propriétés vérifiées par les tests

Ces propriétés sont vérifiées sur les exécutions jouées, et seulement sur elles.

1. **Exclusion mutuelle.** Elle est vérifiée par un compteur exact en mémoire (`TokenNodeConcurrencyTest`), par observation sur 5 microservices HTTP réels et par le garde-fou ZooKeeper.
2. **Unicité des jetons sous concurrence.** Elle est vérifiée sur un nœud soumis à 40 appels simultanés, sur 20 répétitions.
3. **Traitement des doublons et des messages en retard.** Il repose sur les numéros de transfert et sur `lastReleased`.
4. **Absence d'interblocage et de famine.** Elle est observée sur les scénarios joués : tout le monde termine ses repas, et chaque philosophe mange au moins 5 fois en 8 s.
5. **Robustesse aux pertes, doublons, lenteurs et absences temporaires de pairs.**
6. **Cohérence des horloges logiques** envoyées au moniteur.

### Propriétés qui nécessiteraient une vérification formelle

1. **L'exclusion mutuelle pour toutes les exécutions possibles.** Les tests n'explorent qu'une petite partie des entrelacements et des ordres de livraison. Une preuve passerait par un invariant, par exemple : pour chaque fourchette, le nombre d'exemplaires du jeton (détenu ou en transit, doublons exclus) vaut 1. On pourrait aussi faire vérifier un modèle par TLA+/TLC ou SPIN.
2. **L'absence d'interblocage et de famine dans toutes les exécutions.** Ce sont des propriétés de vivacité : elles ne peuvent pas être réfutées par un test fini, seulement observées. Elles dépendent aussi d'hypothèses d'équité (tout message réessayé finit par arriver) qu'un model checker sait exprimer.
3. **Une borne d'équité.** Il s'agirait du nombre maximal de repas des autres pendant qu'un philosophe attend. Les tests ne mesurent que des moyennes.

### Limites de la stratégie de test

1. **Tests dépendant du temps.** Les durées de repas et de réflexion, les délais et les répétitions réduisent le risque de résultats instables sans le supprimer. Une machine très chargée peut faire échouer un test de durée sans qu'il y ait de défaut.
2. **Une seule machine.** Le réseau local ne produit ni partition réseau réelle, ni latences variables, ni réordonnancement au niveau TCP.
3. **Kafka remplacé dans le test d'intégration.** Le moniteur n'y est pas testé.
4. **Pannes définitives non couvertes par le protocole (3.3).**
   1. Un philosophe arrêté emporte ses jetons, et ses voisins restent bloqués. Ce cas a été constaté manuellement.
   2. Un philosophe redémarré recrée le jeton de sa fourchette alors qu'il peut exister ailleurs : le protocole ne prévoit pas de reprise après redémarrage.
   La solution ZooKeeper (3.4) traite le premier cas grâce aux sessions.
5. **Moniteur.** Il affiche le dernier événement reçu et ne détecte pas qu'un philosophe est arrêté.
6. **Test existant mal construit.** `TokenNodeTest.unTransfertEnDoublonEstIgnore` échoue. Son scénario renvoie le jeton au nœud 1 alors que la demande du philosophe 0 n'est pas terminée : le nœud le recède alors légitimement. Le protocole n'est pas en cause. Le comportement que ce test visait est couvert par `TokenNodeSimultaneousRequestsTest.desDoublonsSimultanesDUnJetonNeSontComptesQuUneFois`.

## Lancement

```powershell
cd philosopher_supervised_service_p3_jeton
.\mvnw test "-Dtest=*Test*,!TokenNodeTest#unTransfertEnDoublonEstIgnore"

cd ..\philosopher_zk_service
.\mvnw test
```

Durée indicative : environ 1 à 2 minutes pour la 3.3 (démarrage de 11 contextes Spring Boot) et moins d'une minute pour la 3.4.

## Résultats

Exécution du 5 décembre 2026, sous Windows, Java 21, Spring Boot 4.1.2 et Curator 5.9.0. Les tests de la partie 5 ne relèvent pas de la partie 4 au sens du sujet, mais ils sont regroupés ici pour que tous les résultats soient au même endroit.

| Service | Tests exécutés | Échecs | Erreurs | Durée |
|---|---|---|---|---|
| `philosopher_supervised_service_p3_jeton` (3.3) | 109 | 0 | 0 | 54,8 s |
| `philosopher_zk_service` (3.4) | 8 | 0 | 0 | 17,9 s |
| `philosopher_graph_service` (partie 5) | 24 | 0 | 0 | 41,1 s |

Détail pour la 3.3 :

| Classe | Exécutions |
|---|---|
| `TokenNodeProtocolTest` | 12 |
| `TokenNodeSimultaneousRequestsTest` | 80 (4 tests × 20 répétitions) |
| `TokenNodeTest` | 7 (le test mal construit est exclu) |
| `HttpPeerNetworkResilienceTest` | 5 |
| `TokenNodeConcurrencyTest` | 2 |
| `PhilosophersIntegrationTest` | 2 |
| `PhilosopherServiceApplicationTests` | 1 |

Détail pour la 3.4 : `ForkLockManagerTest` 5, `ForkLockConcurrencyTest` 1, `ForkLockResilienceTest` 2. Pendant le test de coupure, le philosophe détecte la perte de connexion (le test vérifie `lostLocks` égal à 1), puis le client passe en `RECONNECTED` : la session survit au redémarrage du serveur.

Détail pour la partie 5 : `VertexPartitionerTest` 9, `TaskSchedulerTest` 7, `MasterWorkerIntegrationTest` 8. Le test d'intégration a affiché « 23 cibles accessibles sur 39 » : le parcours distribué a bien été comparé au parcours séquentiel sur des cibles accessibles et inaccessibles.

La liste des tests essentiels de toutes les parties est dans [`tests/README.md`](tests/README.md).

Nombre de repas par philosophe et nombre d'observations du test d'intégration : à relever avec
`.\mvnw test "-Dtest=PhilosophersIntegrationTest" | Select-String "gration\]"`.
