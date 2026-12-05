# Partie 5 : architecture Master–Worker, calcul distribué sur un graphe

## En bref

On change de problème, mais pas d'acteurs. Un **graphe** est un ensemble de points (les nœuds) reliés par des liens (les arêtes), comme un réseau social où les nœuds sont des personnes et les arêtes des amitiés. Le **degré** d'un nœud est son nombre de liens, par exemple le nombre d'amis d'une personne.

Un philosophe, le **Master**, possède un très grand graphe : jusqu'à un million de nœuds et cinq millions d'arêtes, générés au hasard. Plutôt que de tout compter seul, il découpe le graphe en 8 morceaux et les confie à 4 autres philosophes, les **Workers**. Chaque Worker libre vient chercher le morceau suivant. Chaque Worker compte les liens de ses nœuds et renvoie son résultat. Le Master assemble le tout.

```mermaid
flowchart LR
    M[Master<br/>philosophe 0] -- "un morceau du graphe" --> W1[Worker 1]
    M -- "un morceau" --> W2[Worker 2]
    M -- "un morceau" --> W3[Worker 3]
    M -- "un morceau" --> W4[Worker 4]
    W1 & W2 & W3 & W4 -- "degrés de mes nœuds" --> M
```

Trois difficultés se posent :
1. **Les liens qui traversent deux morceaux risquent d'être comptés deux fois.** Solution : chaque Worker ne compte que les extrémités qui appartiennent à son morceau.
2. **Un Worker peut tomber en panne ou répondre en retard.** Solution : le Master redonne la tâche à un autre Worker, et garde la première réponse reçue pour chaque morceau.
3. **Plus de Workers ne veut pas forcément dire plus rapide.** On l'a mesuré : envoyer une arête par le réseau coûte bien plus cher que de la compter.

La même organisation sert ensuite à répondre à une autre question : peut-on aller d'un nœud A à un nœud B en suivant les liens ? C'est le problème d'accessibilité.

---

Service `philosopher_graph_service`, lancé en 5 instances du même programme.
Le philosophe 0 joue le rôle de Master (port 8301). Les philosophes 1 à 4 sont des Workers (ports 8302 à 8305).
Toutes les instances exposent les endpoints Worker ; seul le Master reçoit la liste des Workers (`graph.workers`).
Les échanges passent par HTTP en JSON.

## 1. Architecture

```
                 GET /master/degree, /master/reach, /master/benchmark
                                   |
                         +-------------------+
                         |  Master (8301)    |  génère le graphe (graine), partitionne,
                         |  MasterService    |  distribue, rassemble, vérifie
                         |  TaskScheduler    |
                         +-------------------+
              POST /worker/degree   |   POST /worker/reach/partition, /worker/reach/expand
         +---------------+----------+----------+---------------+
         |               |                     |               |
   Worker 1 (8302)  Worker 2 (8303)     Worker 3 (8304)  Worker 4 (8305)
   DegreeWorker     ReachWorker         WorkerFaults (pannes simulées)
```

| Classe | Rôle |
|---|---|
| `GraphGenerator`, `Graph`, `Adjacency` | Graphe aléatoire reproductible (liste d'arêtes), listes de successeurs (CSR) |
| `VertexPartitioner` | Partitionnement par nœuds et construction des tâches |
| `TaskScheduler` | Distribution des tâches, relance, copies de secours, premier résultat retenu |
| `MasterService`, `MasterController` | Calcul des degrés, parcours distribué, mesures |
| `DegreeWorker`, `ReachWorker`, `WorkerController` | Calcul côté Worker |
| `WorkerFaults` | Panne simulée : arrêt (503), délai, taux d'erreurs 500, réglables à chaud |
| `SequentialAlgorithms` | Calcul séquentiel de référence, utilisé pour vérifier chaque résultat |

## 2. Partitionnement et données transmises

1. **Partitionnement par nœuds.** Le nœud v appartient à la partition `v mod P`, avec P = nombre de Workers × 2. Deux tâches par Worker donnent un grain plus fin : un Worker rapide en traite davantage, et une relance coûte moins cher.
2. **Données transmises pour les degrés (`DegreeTask`).** La tâche de la partition p contient le numéro p, le nombre P et toutes les arêtes qui ont au moins une extrémité dans p, sous forme de deux tableaux `from[]` et `to[]`. Le volume total envoyé vaut m plus le nombre d'arêtes de coupe. Ce nombre est renvoyé dans `cutEdges` et vérifié par `VertexPartitionerTest`.
3. **Données transmises pour l'accessibilité (`ReachPartition`).** La partition contient les nœuds de p et leurs successeurs, au format CSR. Elle est envoyée une fois au Worker qui traite p. Chaque niveau du parcours n'envoie ensuite que la liste des nœuds à développer (`ExpandRequest`).

## 3 et 4. Calcul des Workers et absence de double comptage

1. Le Worker de la partition p parcourt ses arêtes. Pour chaque arête (u, v), il ajoute 1 au degré de u si u appartient à p, et 1 au degré de v si v appartient à p.
2. Une arête de coupe (u dans p, v dans q, avec p différent de q) est envoyée aux deux Workers. Le Worker de p compte seulement u, celui de q seulement v. Chaque extrémité est donc comptée exactement une fois.
3. Chaque nœud n'apparaît que dans le résultat de sa propre partition. Le Master se contente de recopier les degrés partiels dans le tableau final, sans aucune somme entre partitions.
4. Le Master vérifie que le résultat est égal au calcul séquentiel, et que la somme des degrés vaut 2m. Le champ `verified` en rend compte.

## 5. Communications

| Appel | Sens | Contenu |
|---|---|---|
| `POST /worker/degree` | Master vers Worker | `DegreeTask` ; la réponse est un `DegreeResult` (nœuds, degrés) |
| `POST /worker/reach/partition` | Master vers Worker | `ReachPartition` |
| `POST /worker/reach/expand` | Master vers Worker | `ExpandRequest` ; la réponse est un `ExpandResult` (successeurs). Le code 409 signifie que la partition est inconnue : le Master l'envoie puis réessaie |
| `DELETE /worker/reach/{jobId}` | Master vers Worker | Libère la mémoire en fin de parcours |
| `POST /worker/faults` | Opérateur vers Worker | Panne simulée : `down`, `delayMs`, `failureRate` |

## 6. Worker indisponible ou en retard

`TaskScheduler` applique quatre règles.

1. **Modèle « pull ».** Chaque Worker a un thread côté Master qui vient chercher une tâche dès que le Worker est libre.
2. **Échec.** Un Worker arrêté (connexion refusée ou réponse 503), une erreur 500 ou un délai dépassé (`task-timeout-ms`, 10 s) remettent la tâche en tête de file. Un autre Worker la reprend. Le Worker fautif attend ensuite de plus en plus longtemps avant de redemander une tâche (200 ms, puis 400 ms, 800 ms, jusqu'à 5 s).
3. **Retard.** Quand la file est vide, un Worker libre lance une copie d'une tâche en cours depuis plus de `speculate-after-ms` (2 s). C'est le principe des « backup tasks » de MapReduce. Le Master n'attend donc pas le plus lent des Workers.
4. **Correction.** Pour chaque partition, seul le premier résultat reçu est retenu (`putIfAbsent`). Une copie ou un Worker en retard qui répond ensuite est ignoré (`lateIgnored`). Comme une partition n'est jamais comptée deux fois et que le calcul d'une partition est déterministe, le résultat final ne dépend ni des relances ni des retards.

Si une tâche échoue 10 fois (`max-attempts`), par exemple parce que tous les Workers sont arrêtés, le calcul est abandonné et le Master répond 503.

## Accessibilité : parcours en largeur distribué

1. Le Master tient l'ensemble des nœuds visités et la frontière courante, en commençant par {s}.
2. À chaque niveau, il découpe la frontière par partition et envoie à chaque Worker les nœuds qui lui appartiennent.
3. Chaque Worker renvoie leurs successeurs. Le Master garde ceux qui ne sont pas encore visités, qui forment la frontière suivante.
4. Le parcours s'arrête dès que t est visité (t est accessible) ou que la frontière est vide (t n'est pas accessible). Si t est accessible, le nombre de niveaux est égal à la distance de s à t.
5. **Affinité.** La partition p est confiée de préférence au même Worker à chaque niveau, puisqu'il l'a déjà en mémoire. Si ce Worker tombe ou reste occupé plus de `steal-after-ms`, un autre Worker prend la tâche. Il reçoit alors la partition, après un code 409. Le nombre d'envois de partitions est donné dans `partitionLoads`.

## Lancement

```powershell
cd philosopher_graph_service
.\mvnw package -DskipTests
foreach ($i in 0..4) { $port = 8301 + $i; Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd '$PWD'; `$env:PHILOSOPHER_ID='philosophe-$i'; `$env:PORT=$port; java -jar target\philosopher_graph_service-0.0.1-SNAPSHOT.jar" }
```

Exemples, à ouvrir dans le navigateur ou avec `Invoke-RestMethod` :

1. Degrés : http://localhost:8301/master/degree?nodes=200000&edges=1000000
2. Accessibilité : http://localhost:8301/master/reach?nodes=100000&edges=200000&source=0&target=99999
3. Mesures : http://localhost:8301/master/benchmark?problem=degree&nodes=500000&edges=2000000&workers=1,2,3,4&repeat=3
4. Panne d'un Worker : `Invoke-RestMethod -Method Post "http://localhost:8303/worker/faults?down=true"`
5. Worker lent : `Invoke-RestMethod -Method Post "http://localhost:8302/worker/faults?delayMs=5000"`
6. Retour à la normale : `Invoke-RestMethod -Method Post "http://localhost:8303/worker/faults?down=false&delayMs=0&failureRate=0"`

## 7. Évaluation des performances

L'endpoint `/master/benchmark` génère un graphe une fois, puis mesure le calcul distribué avec 1, 2, 3 et 4 Workers. Il retient la médiane de 3 exécutions, après une exécution d'échauffement, et donne aussi le temps séquentiel du même calcul sur le Master.

### Résultats

Mesures du 5 décembre 2026 sur un seul PC Windows, avec les 5 instances lancées en local. Toutes les lignes relevées indiquent `verified: true`, sauf deux où ce champ n'a pas été relevé : l'accessibilité sur 500 000 nœuds et les degrés sur 1 000 000 de nœuds, avec 4 Workers. Les temps sont en millisecondes ; l'accélération est calculée par rapport à 1 Worker.

| Problème | Nœuds | Arêtes | 1 Worker | 2 Workers | 3 Workers | 4 Workers | Séquentiel |
|---|---|---|---|---|---|---|---|
| degree | 100 000 | 500 000 | 189 | 189 (×1,00) | 123 (×1,54) | 133 (×1,42) | 1 à 2 |
| degree | 500 000 | 2 000 000 | 1 614 | 964 (×1,67) | 508 (×3,18) | 358 (×4,51) | 12 à 17 |
| degree | 1 000 000 | 5 000 000 | 3 671 | 2 287 (×1,61) | 1 523 (×2,41) | 1 105 (×3,32) | 49 à 63 |
| reach | 100 000 | 200 000 | 203 | 115 (×1,77) | 167 (×1,22) | 285 (×0,71) | 1 |
| reach | 500 000 | 1 000 000 | 384 | 418 (×0,92) | 343 (×1,12) | 338 (×1,14) | 6 |

### Analyse

1. **Le calcul distribué est toujours plus lent que le calcul séquentiel.** Pour 1 000 000 de nœuds, le meilleur temps distribué (1 105 ms) reste environ 20 fois plus long que le calcul séquentiel (environ 50 ms). Compter un degré coûte une addition par arête, alors que chaque arête doit être sérialisée en JSON, envoyée en HTTP puis désérialisée. Le temps mesuré est presque entièrement un temps de communication.
2. **Les degrés passent bien à l'échelle avec le nombre de Workers, d'autant mieux que le graphe est grand.** Sur 100 000 nœuds, le gain plafonne à ×1,5 dès 3 Workers : le coût fixe de chaque calcul (création des tâches, connexions, assemblage) domine. Sur 500 000 et 1 000 000 de nœuds, le temps baisse à chaque Worker ajouté, jusqu'à ×4,51 et ×3,32 avec 4 Workers.
3. **L'accélération de ×4,51 avec 4 Workers dépasse le nombre de Workers.** Deux explications sont possibles, et ce sont des hypothèses non vérifiées. D'abord, le Master sérialise les tâches dans un thread par Worker : plus de Workers, c'est aussi plus de cœurs du Master qui préparent les envois en parallèle. Ensuite, des tâches plus petites (8 partitions au lieu de 2) produisent des messages JSON plus courts, plus faciles à traiter pour le ramasse-miettes de la JVM.
4. **L'accessibilité ne profite presque pas des Workers.** Sur 100 000 nœuds, le meilleur temps est obtenu avec 2 Workers, et 4 Workers sont plus lents qu'un seul (×0,71). Sur 500 000 nœuds, le temps reste entre 338 et 418 ms quel que soit le nombre de Workers. Chaque niveau du parcours est une barrière : il coûte au moins un aller-retour HTTP par partition, même quand la frontière ne contient que quelques nœuds. Plus de Workers signifie plus de partitions, donc plus de requêtes et d'envois de partitions par niveau, pour un travail utile très faible.
5. **Une seule machine.** Les 5 processus se partagent les mêmes cœurs et la même mémoire. Au-delà du nombre de cœurs disponibles, ajouter des Workers ne peut plus accélérer, et sur plusieurs machines la latence réseau réelle s'ajouterait au coût des échanges.

### Limites du parallélisme

1. **Rapport calcul sur communication.** La distribution n'est rentable que si le traitement d'un élément coûte plus cher que son transfert, ou si le graphe ne tient pas en mémoire sur une seule machine. Ce n'est pas le cas du calcul des degrés.
2. **Partie séquentielle du Master (loi d'Amdahl).** La génération, le partitionnement et l'assemblage restent sur le Master, en O(m), quel que soit le nombre de Workers. L'accélération est bornée par cette fraction.
3. **Volume de communication.** Avec un partitionnement par v mod P sur un graphe aléatoire, une arête est de coupe avec une probabilité (P-1)/P. Le volume envoyé tend vers 2m quand P augmente : ajouter des Workers augmente le trafic.
4. **Synchronisation du parcours en largeur.** Le nombre de niveaux dépend de la distance entre s et t, pas du nombre de Workers. Chaque niveau attend le Worker le plus lent, et le Master, qui tient l'ensemble des visités, reste un goulot d'étranglement. Un parcours où chaque Worker filtre lui-même ses nœuds visités réduirait le trafic, au prix de plus d'état réparti.
5. **Le Master est un point unique de défaillance.** Les Workers sont remplaçables, pas le Master. Il faudrait persister l'état des calculs, ou élire un nouveau Master, par exemple avec ZooKeeper comme en 3.4.

## Tests

```powershell
.\mvnw test
```

| Fichier | Ce qui est vérifié |
|---|---|
| `VertexPartitionerTest` | Arête de coupe envoyée aux deux partitions et comptée une fois par extrémité ; boucle comptée 2 ; degrés distribués égaux aux degrés séquentiels pour 1, 2, 3, 8 et 64 partitions ; volume envoyé égal à m plus les arêtes de coupe ; partitions d'accessibilité disjointes et complètes |
| `TaskSchedulerTest` | Exécution sans panne ; tâches d'un Worker en panne relancées ailleurs ; Worker lent doublé sans être attendu ; pas de double comptage malgré les copies ; abandon si tous les Workers sont en panne ; affinité respectée, et reprise si le Worker préféré tombe |
| `MasterWorkerIntegrationTest` | 1 Master et 3 Workers Spring Boot réels en HTTP : degrés exacts ; Worker arrêté ; Worker lent contourné ; 30 % d'erreurs aléatoires rattrapées ; accessibilité égale au parcours séquentiel sur 39 cibles ; parcours avec un Worker arrêté ; appel HTTP au Master ; mesures pour 1, 2 et 3 Workers |
