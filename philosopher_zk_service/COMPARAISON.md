# Comparaison 3.3 (protocole par jetons) et 3.4 (verrou distribué ZooKeeper)

## Synthèse

| Critère | 3.3 Jetons | 3.4 ZooKeeper |
|---|---|---|
| Coordinateur | Aucun : les N philosophes s'échangent des messages HTTP | Service de coordination ZooKeeper, partagé par tous |
| Exclusion mutuelle | Un jeton unique par fourchette, numéroté pour écarter les doublons | Nœud séquentiel de plus petit numéro dans `/locks/fork-k` |
| Interblocage | Évité par la priorité totale (horodatage de Lamport, puis identifiant) | Évité par l'ordre global sur les ressources (fourchette basse puis haute) |
| Équité | Ordre global des demandes par horodatage de Lamport | File FIFO par fourchette (nœuds séquentiels) |
| Messages par repas | Croît avec N : N-1 demandes, N-1 avis de fin, 1 ou 2 jetons, plus les retransmissions | Indépendant de N : quelques requêtes ZooKeeper par verrou (création, lecture des enfants, surveillance du prédécesseur, suppression) |
| Panne d'un philosophe | Le jeton qu'il détient est perdu : ses voisins restent bloqués | Ses nœuds éphémères disparaissent à l'expiration de la session : ses voisins reprennent |
| Panne du coordinateur | Sans objet | Plus personne ne mange tant que ZooKeeper est indisponible (ici une seule instance ; en production, un ensemble de 2f+1 serveurs tolère f pannes) |
| Pertes et doublons de messages | Gérés par le code : retransmission toutes les 1000 ms, numéros de séquence, horodatages | Gérés par ZooKeeper (TCP, ordre FIFO par client, sessions) |
| Volume de code de coordination | `TokenNode` : environ 250 lignes, plus le réseau HTTP entre pairs | `ForkLockManager` : environ 170 lignes, dont le garde-fou et les statistiques |
| Point de vigilance | Correction à démontrer soi-même (preuve ou vérification formelle) | Un philosophe isolé (pause longue, coupure réseau) peut se croire encore propriétaire après l'expiration de sa session : il faut surveiller l'état de la connexion, ce que fait `ForkLockManager` |

## Analyse

1. **Correction.** Les deux solutions garantissent l'exclusion mutuelle en fonctionnement normal. La 3.3 la garantit par l'unicité du jeton. Sa correction repose sur notre propre raisonnement et sur nos tests (`TokenNodeTest`, `TokenNodeConcurrencyTest`). La 3.4 délègue cette garantie à une recette éprouvée de ZooKeeper. Elle n'ajoute qu'un ordre de prise des verrous et un garde-fou.
2. **Interblocage et famine.** En 3.3, toutes les demandes sont totalement ordonnées par (horodatage, identifiant) : la plus ancienne finit toujours par être servie. En 3.4, l'ordre croissant des fourchettes casse le cycle d'attente. La file FIFO de chaque verrou garantit qu'un philosophe en attente sera servi après un nombre fini de repas de ses voisins. Les deux approches évitent la famine. Celle de la 3.3 donne un ordre global, celle de la 3.4 un ordre par fourchette.
3. **Tolérance aux pannes.** C'est la principale différence observée. En 3.3, arrêter le philosophe 2 bloque définitivement les philosophes 1 et 3, car le jeton de la fourchette 2 ou 3 disparaît avec lui. En 3.4, ZooKeeper libère les verrous du philosophe arrêté à l'expiration de sa session, soit 10 s ici. En contrepartie, la 3.4 introduit une dépendance : si ZooKeeper tombe, tout le système s'arrête.
4. **Passage à l'échelle.** En 3.3, chaque repas diffuse des messages à tous les philosophes : le trafic total croît comme N². En 3.4, le coût d'un repas ne dépend pas de N, car chaque philosophe ne surveille que son prédécesseur dans la file. En revanche, tout le trafic passe par ZooKeeper.
5. **Parallélisme.** Dans les deux cas, un philosophe peut détenir une fourchette pendant qu'il attend l'autre. En 3.4, l'ordre croissant fait attendre le philosophe 4 sur la fourchette 0 en premier. Avec ce schéma de prise, au plus 2 philosophes sur 5 mangent en même temps, comme en 3.3.

## Mesures à relever pour le rapport

1. **Attente avant de manger.** En 3.4, `avgWaitMs` et `maxWaitMs` sont donnés par `/zk/status` sur les ports 8201 à 8205. En 3.3, relevez l'écart entre les horodatages HUNGRY et EATING dans les logs ou sur le tableau de bord.
2. **Nombre de repas par philosophe sur 5 minutes.** Ce compteur sert à juger l'équité. En 3.4, il s'agit de `meals` dans `/zk/status`. En 3.3, comptez les lignes EATING dans les logs.
3. **Temps de reprise des voisins après l'arrêt du philosophe 2.** On attend un blocage en 3.3, et une reprise en moins de 10 s environ en 3.4.
4. **Violations détectées par le garde-fou.** Le compteur `violations` doit rester à 0.
