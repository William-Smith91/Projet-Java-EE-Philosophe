# Partie 3.4 : philosophes coordonnés par verrou distribué ZooKeeper

Même cycle (Penser, Avoir faim, Manger) et mêmes événements Kafka que la 3.3 : `monitor_service_p3` s'utilise sans modification.
Le protocole par jetons est remplacé par la recette de verrou de ZooKeeper, via Apache Curator 5.9.0 (`InterProcessMultiLock`).

## Fonctionnement

1. Le philosophe i utilise les fourchettes i et (i+1) mod N, comme en 3.3.
2. Chaque fourchette k est un verrou ZooKeeper sous `/philosophers/locks/fork-k`. Prendre le verrou revient à créer un nœud `EPHEMERAL_SEQUENTIAL` : le plus petit numéro détient le verrou, les suivants attendent dans l'ordre (file FIFO).
3. Les deux verrous sont toujours pris dans l'ordre croissant des numéros de fourchette. Le philosophe 4 prend donc la 0 avant la 4. Cet ordre global empêche toute attente circulaire, donc tout interblocage.
4. Les nœuds sont éphémères : si un philosophe tombe, ZooKeeper supprime ses nœuds à l'expiration de sa session (10 s), et ses fourchettes redeviennent disponibles.
5. Garde-fou : pendant le repas, le philosophe crée `/philosophers/in-use/fork-k`. Si ce nœud existe déjà, une violation de l'exclusion mutuelle est comptée et journalisée en `ERROR`.
6. Si la connexion à ZooKeeper est suspendue ou perdue pendant un repas, le philosophe interrompt son repas, car l'exclusivité n'est plus garantie.

## Fichiers

| Fichier | Rôle |
|---|---|
| `ForkLockManager.java` | Verrous des deux fourchettes, garde-fou, statistiques. Sans Spring ni Kafka. |
| `Philosopher.java` | Cycle de vie et envoi des événements Kafka (repris de la 3.3). |
| `ZooKeeperConfig.java` | Client Curator (`localhost:2181`, session 10 s). |
| `StatusController.java` | `GET /zk/status` : état, fourchettes, repas, attente moyenne et maximale, violations. |
| `ForkLockManagerTest.java` | Tests unitaires avec un serveur ZooKeeper embarqué. |
| `ForkLockConcurrencyTest.java` | 5 philosophes, 20 repas chacun, en parallèle. |

## Tests

Les tests démarrent leur propre serveur ZooKeeper en mémoire (`curator-test`) : Docker n'est pas nécessaire.

```powershell
cd philosopher_zk_service
.\mvnw test
```

## Lancement

1. Kafka et ZooKeeper (depuis la racine du dépôt) : `docker compose up -d kafka zookeeper`
2. Monitor : `cd monitor_service_p3; .\mvnw spring-boot:run`
3. Compilation : `cd philosopher_zk_service; .\mvnw package -DskipTests`
4. 5 philosophes, ports 8201 à 8205 :

```powershell
foreach ($i in 0..4) { $port = 8201 + $i; Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd '$PWD'; `$env:PHILOSOPHER_INDEX=$i; `$env:PORT=$port; java -jar target\philosopher_zk_service-0.0.1-SNAPSHOT.jar" }
```

5. Observation : tableau de bord sur http://localhost:8090, état d'un philosophe sur http://localhost:8201/zk/status.
6. File d'attente d'une fourchette dans ZooKeeper :

```powershell
docker compose exec zookeeper zkCli.sh -server localhost:2181 ls /philosophers/locks/fork-1
```

## Scénarios de panne

1. Panne d'un philosophe : fermez la fenêtre du philosophe 2. Ses voisins 1 et 3 reprennent au plus tard après l'expiration de la session (10 s). En 3.3, ils restent bloqués.
2. Panne de ZooKeeper : `docker compose stop zookeeper`. Les philosophes journalisent `connexion ZooKeeper SUSPENDED` puis `LOST`, interrompent leur repas et restent HUNGRY. Après `docker compose start zookeeper`, ils reprennent.
