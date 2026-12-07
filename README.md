# Le dîner des philosophes en microservices

Projet de Master Informatique (Java EE, Spring Boot) : du comportement naïf à l'exclusion mutuelle distribuée, puis au calcul distribué et au déploiement.

[![CI/CD](https://github.com/William-Smith91/Projet-Java-EE-Philosophe/actions/workflows/ci.yml/badge.svg?branch=Florian)](https://github.com/William-Smith91/Projet-Java-EE-Philosophe/actions/workflows/ci.yml)

## Le problème :

Cinq philosophes sont assis autour d'une table ronde. Entre chaque paire de voisins se trouve une fourchette : il y a donc 5 fourchettes. Chaque philosophe alterne trois états : il **pense**, puis il **a faim**, puis il **mange**, et recommence. Pour manger, il lui faut les **deux** fourchettes qui l'entourent, la sienne et celle de son voisin.

```mermaid
flowchart LR
    P0((Philosophe 0)) --- F1[fourchette 1] --- P1((Philosophe 1)) --- F2[fourchette 2] --- P2((Philosophe 2))
    P2 --- F3[fourchette 3] --- P3((Philosophe 3)) --- F4[fourchette 4] --- P4((Philosophe 4))
    P4 --- F0[fourchette 0] --- P0
```

Ce petit problème, posé par Dijkstra en 1965, résume les difficultés de tout système où plusieurs programmes partagent des ressources.

1. **Exclusion mutuelle.** Une fourchette ne doit jamais être tenue par deux philosophes à la fois.
2. **Interblocage.** Si chacun prend sa fourchette de gauche en même temps, tous attendent celle de droite, et plus personne ne mange.
3. **Famine.** Un philosophe malchanceux ne doit pas attendre indéfiniment pendant que ses voisins mangent.

Dans ce projet, **chaque philosophe est un programme indépendant** (un microservice Spring Boot), qui communique avec les autres par le réseau. C'est ce qui rend le problème difficile : il n'y a pas de mémoire commune, les messages peuvent se perdre ou arriver en retard, et un programme peut tomber en panne.

## Le parcours, étape par étape

| Partie | Idée | Résultat | Dossier et explications |
|---|---|---|---|
| 1 | Philosophes « gâtés » : chacun a ses propres fourchettes. On met en place le cycle de vie et un tableau de bord qui reçoit les événements par Kafka | Fonctionne | [`philosopher_service`](philosopher_service/README.md) |
| 2 | Un superviseur central distribue les fourchettes une par une, sans vérification. On montre ses failles | Failles démontrées par des tests | [`supervisor_service2`](supervisor_service2/README.md) |
| 3.1 et 3.2 | Le superviseur attribue les deux fourchettes d'un coup, d'abord sans verrou, puis avec un verrou (section critique) | Client écrit, superviseur à compléter | [`philosopher_supervised_service_p3`](philosopher_supervised_service_p3/README.md) |
| 3.3 | Plus de superviseur : les philosophes se passent des jetons, avec un protocole distribué horodaté | Fonctionne et est testé | [`philosopher_supervised_service_p3_jeton`](philosopher_supervised_service_p3_jeton/README.md) |
| 3.4 | Même problème résolu avec un outil spécialisé, ZooKeeper (verrous distribués), et comparaison avec la 3.3 | Fonctionne et est testé | [`philosopher_zk_service`](philosopher_zk_service/README.md) |
| 4 | Stratégie de tests : unitaires, intégration, concurrence, résilience, analyse | 117 tests au vert | [`docs/PARTIE4_TESTS.md`](docs/PARTIE4_TESTS.md) |
| 5 | Un philosophe « Master » répartit un calcul sur un grand graphe entre 4 philosophes « Workers » | Fonctionne, mesuré | [`philosopher_graph_service`](philosopher_graph_service/README.md) |
| 6 | Conteneurs Docker, orchestration Kubernetes, chaîne CI/CD, supervision | Déployé sur Kubernetes | [`deploy`](deploy/README.md) |

## Petit lexique

| Terme | Signification dans ce projet |
|---|---|
| Microservice | Petit programme autonome qui rend un seul service et dialogue avec les autres par le réseau. Ici, chaque philosophe en est un |
| Spring Boot | Cadre Java qui permet d'écrire rapidement un microservice web |
| HTTP | Le protocole du web. Les services s'envoient des requêtes, comme un navigateur demande une page |
| Kafka | Service de messagerie : les philosophes y déposent leurs événements (« j'ai faim », « je mange »…), et le tableau de bord les lit quand il veut |
| Horloge logique | Compteur que chaque philosophe augmente à chaque événement. Il permet de remettre les événements dans l'ordre sans se fier à l'heure des machines |
| Section critique | Morceau de code qui modifie une donnée partagée et ne doit être exécuté que par un seul programme à la fois |
| Verrou | Mécanisme qui garantit qu'un seul programme entre dans une section critique |
| Jeton | Objet unique qui circule entre les philosophes : celui qui le détient a le droit d'utiliser la fourchette correspondante |
| ZooKeeper | Service de coordination, utilisé en entreprise pour réaliser des verrous distribués fiables |
| Docker | Outil qui emballe un programme et tout ce dont il a besoin dans un conteneur, identique sur toutes les machines |
| Kubernetes | Chef d'orchestre de conteneurs : il les démarre, les surveille et les redémarre en cas de panne |
| CI/CD | Intégration et livraison continues : à chaque envoi de code sur GitHub, les tests et la construction se lancent automatiquement |

## Architecture générale

```mermaid
flowchart TB
    subgraph Philosophes
        A[Philosophe 0] & B[Philosophe 1] & C[Philosophe 2] & D[Philosophe 3] & E[Philosophe 4]
    end
    Philosophes -- "événements HUNGRY / EATING / DONE" --> K[(Kafka)]
    K --> M[Moniteur<br/>tableau de bord :8090]
    Philosophes <-- "qui peut manger ?" --> COORD{{Coordination<br/>superviseur, jetons ou ZooKeeper<br/>selon la partie}}
    P[Prometheus :9090] -. "métriques" .-> Philosophes
```

Le principe ne change pas d'une partie à l'autre : les philosophes publient leurs événements dans Kafka, et le moniteur les affiche. Seule la **manière d'obtenir les fourchettes** change : rien en partie 1, un superviseur en partie 2 et 3.1/3.2, des jetons en 3.3, ZooKeeper en 3.4.

## Prérequis

1. **Java 21**, puisque chaque service utilise son propre Maven (`mvnw`).
2. **Docker Desktop**, pour Kafka et ZooKeeper, et pour la partie 6.
3. **Git**.
4. Environ **15 Go libres** sur le disque, pour les images Docker.

Les services ajoutés avant la partie 3.4 ont été envoyés sur GitHub par le site web, qui ignore les dossiers cachés : il leur manque le dossier `.mvn`. Pour le recréer dans tous les services d'un coup, lancez à la racine du dépôt :

```powershell
$p = "wrapperVersion=3.3.2`r`ndistributionType=only-script`r`ndistributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.zip"; foreach ($d in Get-ChildItem -Directory) { if (Test-Path "$($d.FullName)\mvnw.cmd") { New-Item -ItemType Directory -Force "$($d.FullName)\.mvn\wrapper" | Out-Null; Set-Content "$($d.FullName)\.mvn\wrapper\maven-wrapper.properties" $p -Encoding ascii } }
```

## Démarrage rapide

**Tout le système en une commande** (partie 3.4, partie 5 et supervision) :

```powershell
docker compose -f deploy/docker-compose.yml up -d --build
```

Ensuite, trois adresses à ouvrir dans le navigateur :

1. http://localhost:8090 : le tableau de bord des philosophes.
2. http://localhost:8301/master/degree?nodes=200000&edges=1000000 : un calcul distribué sur un graphe d'un million d'arêtes.
3. http://localhost:9090 : Prometheus, la supervision.

**Une partie précise, à la main :** démarrez seulement Kafka et ZooKeeper, puis suivez le README de la partie :

```powershell
docker compose up -d kafka zookeeper
```

## Résultats marquants

1. **Partie 2.** Les tests montrent les trois failles du superviseur naïf : une même fourchette donnée à plusieurs philosophes, une fourchette rendue par quelqu'un qui ne la tient pas, et un interblocage complet.
2. **Partie 3.3.** Le protocole par jetons garantit l'exclusion mutuelle même avec 30 % de messages perdus et 30 % de messages en double. Mais si un philosophe s'arrête, le jeton qu'il détient disparaît avec lui, et ses voisins restent bloqués.
3. **Partie 3.4.** Avec ZooKeeper, un philosophe arrêté libère automatiquement ses fourchettes en 10 secondes au plus. En contrepartie, tout le système dépend de ZooKeeper.
4. **Partie 5.** Le calcul des degrés passe bien à l'échelle avec le nombre de Workers (jusqu'à ×4,5 avec 4 Workers sur 2 millions d'arêtes). Il reste pourtant 20 fois plus lent que le calcul sur une seule machine, car envoyer une arête coûte bien plus cher que de la compter.
5. **Partie 6.** Les 14 services tournent sur Kubernetes : 5 philosophes, Master et 4 Workers, moniteur, Kafka, ZooKeeper et Prometheus. Ils sont redémarrés automatiquement en cas de panne et surveillés par 5 alertes.

## Organisation du dépôt

| Dossier | Partie | Rôle |
|---|---|---|
| `philosopher_service`, `monitor_service` | 1 | Philosophe et tableau de bord |
| `supervisor_service2`, `philosopher_supervised_service2`, `monitor_service2` | 2 | Superviseur naïf, philosophe supervisé, tableau de bord |
| `philosopher_supervised_service_p3`, `monitor_service_p3` | 3.1 et 3.2 | Philosophe qui demande ses deux fourchettes d'un coup, tableau de bord |
| `philosopher_supervised_service_p3_jeton` | 3.3 | Protocole distribué par jetons |
| `philosopher_zk_service` | 3.4 | Verrous distribués ZooKeeper et comparaison |
| `docs` | 4 | Rapport technique, stratégie et résultats des tests, fiche des tests essentiels |
| `philosopher_graph_service` | 5 | Master et Workers, calcul sur graphe |
| `deploy`, `.github/workflows` | 6 | Docker Compose, Kubernetes, Prometheus, CI/CD |
| `docker-compose.yml` (racine) | | Kafka et ZooKeeper seuls, pour lancer les parties à la main |

## Contributeurs

* **William Smith** — [@William-Smith91](https://github.com/William-Smith91)
* **Florian Grolleau** — [@Flor5378](https://github.com/Flor5378)
* **Romain Jaffuel** — [@Romain-Jaffuel](https://github.com/Romain-Jaffuel)

## Licence

Ce projet est sous licence **MIT** — voir le fichier [LICENSE](./LICENSE) pour plus de détails.