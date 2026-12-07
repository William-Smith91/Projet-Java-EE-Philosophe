# Partie 3.4 : verrous distribués avec ZooKeeper

Dossier : `philosopher_zk_service`. Le tableau de bord est celui de `monitor_service_p3`. La comparaison détaillée avec la partie 3.3 est dans [`COMPARAISON.md`](COMPARAISON.md).

## En bref

En partie 3.3, on a écrit nous-mêmes un protocole pour se partager les fourchettes. Ici, on confie ce travail à **ZooKeeper**, un service de coordination conçu pour ça et utilisé en entreprise, notamment par Kafka lui-même dans ses anciennes versions. Son rôle s'apparente à celui d'un guichet unique de tickets d'attente.

1. Pour prendre une fourchette, le philosophe prend un ticket numéroté dans la file de cette fourchette.
2. Celui qui a le plus petit ticket tient la fourchette. Les autres attendent, chacun surveillant uniquement le ticket juste devant le sien.
3. Quand la fourchette est rendue, le ticket suivant est servi.

Ces tickets sont **éphémères** : ils sont liés à la connexion du philosophe. S'il plante, ZooKeeper le remarque au bout de 10 secondes et supprime ses tickets. Ses fourchettes redeviennent alors disponibles, alors qu'en partie 3.3 elles restaient bloquées pour toujours.

## Le principe

```mermaid
sequenceDiagram
    participant P0 as Philosophe 0<br/>(fourchettes 0 et 1)
    participant ZK as ZooKeeper
    participant P1 as Philosophe 1<br/>(fourchettes 1 et 2)
    P0->>ZK: ticket dans /locks/fork-0, puis dans /locks/fork-1
    ZK-->>P0: premier des deux files : il mange
    P1->>ZK: ticket dans /locks/fork-1
    Note over P1: deuxième de la file fork-1 :<br/>il surveille le ticket de P0
    P0->>ZK: fin du repas : supprime ses tickets
    ZK-->>P1: le ticket devant toi a disparu
    P1->>ZK: ticket dans /locks/fork-2
    ZK-->>P1: il mange
```

## Les règles

1. **Une fourchette, une file.** Chaque fourchette k est une file de tickets dans ZooKeeper, à l'emplacement `/philosophers/locks/fork-k`. La bibliothèque Apache Curator fournit cette recette de verrou toute faite (`InterProcessMultiLock`).
2. **Ordre de prise, contre l'interblocage.** Un philosophe prend toujours ses deux fourchettes dans l'ordre croissant des numéros. Le philosophe 4, qui utilise les fourchettes 4 et 0, prend donc d'abord la 0. Avec cette règle, il est impossible que chacun attende le suivant en cercle.
3. **Files d'attente, contre la famine.** Chaque file est servie dans l'ordre d'arrivée : premier arrivé, premier servi.
4. **Panne d'un philosophe.** Ses tickets disparaissent à l'expiration de sa session, au bout de 10 secondes, et ses fourchettes sont libérées.
5. **Perte de connexion à ZooKeeper.** Le philosophe ne sait plus s'il possède encore ses fourchettes. Il interrompt alors son repas par prudence.
6. **Garde-fou.** Pendant son repas, le philosophe écrit aussi « j'utilise la fourchette k » dans `/philosophers/in-use`. Si quelqu'un y est déjà inscrit, c'est une violation : elle est comptée et signalée. Ce compteur est resté à 0 dans tous les essais.

## Ce que fait le code

| Fichier | Rôle |
|---|---|
| `ForkLockManager.java` | Prise et libération des deux fourchettes, ordre croissant, garde-fou, surveillance de la connexion, statistiques |
| `Philosopher.java` | Le cycle de vie, repris de la partie 3.3, et l'envoi des événements vers Kafka |
| `ZooKeeperConfig.java` | La connexion à ZooKeeper (`localhost:2181`, session de 10 s) |
| `StatusController.java` | `GET /zk/status` : état, fourchettes, nombre de repas, attente moyenne et maximale, violations |
| `ZkMetrics.java` | Ces mêmes chiffres exposés à Prometheus (partie 6) |

## Lancer

```powershell
docker compose up -d kafka zookeeper
cd monitor_service_p3; .\mvnw spring-boot:run
```

Puis, dans un second terminal :

```powershell
cd philosopher_zk_service
.\mvnw package -DskipTests
foreach ($i in 0..4) { $port = 8201 + $i; Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd '$PWD'; `$env:PHILOSOPHER_INDEX=$i; `$env:PORT=$port; java -jar target\philosopher_zk_service-0.0.1-SNAPSHOT.jar" }
```

Pour observer :
1. http://localhost:8090 : le tableau de bord.
2. http://localhost:8201/zk/status, et de même jusqu'à 8205 : les statistiques de chaque philosophe.
3. Les files d'attente dans ZooKeeper :
   ```powershell
   docker compose exec zookeeper zkCli.sh -server localhost:2181 ls /philosophers/locks/fork-1
   ```

## Ce qu'on a observé

1. **Exclusion mutuelle et équité.** Deux voisins ne mangent jamais ensemble, et les repas sont équilibrés : entre 31 et 33 repas par philosophe sur la même période.
2. **Panne d'un philosophe.** On a fermé la fenêtre du philosophe 2 pendant qu'il mangeait. Ses voisins 1 et 3 ont continué de manger : ses fourchettes ont bien été libérées. En partie 3.3, ils restaient bloqués.
3. **Effet sur le tableau de bord.** Le moniteur affichait encore le philosophe 2 en train de manger, car il n'avait jamais envoyé son événement de fin. Le moniteur ne sait pas détecter qu'un philosophe est arrêté.
4. **Tests.** 8 tests passent : 5 tests unitaires, 1 test de concurrence (5 philosophes, 20 repas chacun) et 2 tests de coupure de ZooKeeper. Ils démarrent leur propre ZooKeeper en mémoire et n'ont pas besoin de Docker.

## Ce qu'on en retient

ZooKeeper rend le système tolérant à la panne d'un philosophe, avec un code plus court que le protocole par jetons. En contrepartie, tout dépend désormais de ZooKeeper : s'il tombe, plus personne ne mange. En production, on en ferait tourner 3 ou 5 exemplaires pour éviter ce point unique de défaillance. Le détail est dans [`COMPARAISON.md`](COMPARAISON.md).
