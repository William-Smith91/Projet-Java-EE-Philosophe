# Partie 6 : approche DevOps

## En bref

Jusqu'ici, on lançait chaque programme à la main, dans une fenêtre par philosophe. Cette partie automatise tout ce qui se passe entre « le code est écrit » et « le système tourne et on le surveille ».

| Outil | Rôle | Analogie |
|---|---|---|
| **Docker** | Emballe chaque service avec tout ce qu'il lui faut (Java, bibliothèques) dans un conteneur, qui tourne à l'identique sur n'importe quelle machine | Un conteneur maritime standard |
| **Docker Compose** | Démarre les 14 conteneurs du système d'une seule commande | Une liste de lancement |
| **Kubernetes** | Fait tourner les conteneurs, vérifie en permanence qu'ils répondent, et redémarre ceux qui tombent | Un chef d'orchestre |
| **Kafka** | Transporte les événements des philosophes vers le tableau de bord, même si celui-ci est momentanément arrêté | Une boîte aux lettres |
| **GitHub Actions (CI/CD)** | À chaque envoi de code, relance tous les tests, vérifie les fichiers de déploiement et fabrique les conteneurs | Un contrôle qualité automatique |
| **Prometheus** | Relève toutes les 15 secondes des mesures sur chaque service (repas, attentes, erreurs) et déclenche des alertes | Un tableau de bord de centrale |

**Résultat :** les 14 services de la partie 3.4 et de la partie 5 tournent sur Kubernetes : 5 philosophes, Master et 4 Workers, moniteur, Kafka, ZooKeeper et Prometheus. Le calcul distribué y donne exactement le même résultat qu'en local, et les 11 services Java sont surveillés.

```mermaid
flowchart LR
    Dev[Code envoyé<br/>sur GitHub] --> CI[GitHub Actions :<br/>tests, vérification,<br/>images Docker]
    CI --> Reg[(Images publiées<br/>sur ghcr.io)]
    Reg --> K8s[Kubernetes :<br/>démarre, surveille,<br/>redémarre]
    K8s --> Prom[Prometheus :<br/>mesures et alertes]
```

---

Ce qui est déployé : la partie 3.4 (5 philosophes coordonnés par ZooKeeper, le moniteur, Kafka et ZooKeeper) et la partie 5 (le Master et 4 Workers du calcul sur graphe), avec Prometheus pour la supervision.

| Élément | Fichier |
|---|---|
| Images Docker | `philosopher_zk_service/Dockerfile`, `philosopher_graph_service/Dockerfile`, `monitor_service_p3/Dockerfile` |
| Pile complète en conteneurs | `deploy/docker-compose.yml` |
| Orchestration Kubernetes | `deploy/k8s/*.yml` (namespace `philosophes`) |
| Supervision | `deploy/prometheus/` et `deploy/k8s/50-prometheus.yml` |
| Chaîne CI/CD | `.github/workflows/ci.yml` |

## 1. Conteneurisation (Docker)

1. **Construction en deux étapes.** Une image Maven compile le service, puis seul le `.jar` est copié dans une image JRE 21. Les dépendances Maven sont téléchargées dans une couche à part, reconstruite seulement quand `pom.xml` change.
2. **Utilisateur non root.** Les images des philosophes et du graphe s'exécutent sous l'utilisateur `philosophe` (uid 10001).
3. **Mémoire.** `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75` adapte la mémoire de la JVM à la limite du conteneur.
4. **Contexte de construction.** Un `.dockerignore` écarte `target/` du contexte envoyé à Docker.

## 2. Communication asynchrone (Kafka)

1. **Kafka sert aux événements.** Les philosophes publient leurs événements HUNGRY, EATING et DONE dans le topic `philosopher-events`, et le moniteur les consomme. Les producteurs ne dépendent pas du moniteur : s'il tombe, les événements restent dans Kafka et il les relit à son redémarrage, grâce à l'offset de son groupe `monitor-service`.
2. **HTTP sert à la coordination.** La coordination demande une réponse immédiate : verrou ZooKeeper en 3.4, tâches Master–Worker en partie 5. Elle reste donc synchrone, en HTTP ou par le protocole ZooKeeper.

## 3. Orchestration (Kubernetes)

| Ressource | Type | Rôle |
|---|---|---|
| `kafka`, `zookeeper` | Deployment et Service | Infrastructure |
| `zk-philosopher` | StatefulSet de 5 pods et service headless | Philosophes 3.4. Le numéro du pod (`zk-philosopher-2`) donne `PHILOSOPHER_INDEX` |
| `monitor` | Deployment et Service LoadBalancer | Tableau de bord sur http://localhost:8090 |
| `graph-worker` | StatefulSet de 4 pods et service headless | Workers, joignables par un nom stable (`graph-worker-0.graph-worker`) |
| `graph-master` | Deployment et Service LoadBalancer | Master sur http://localhost:8301 |
| `prometheus` | Deployment, Service LoadBalancer et ConfigMap | Supervision sur http://localhost:9090 |

Chaque conteneur Java a trois sondes : `startupProbe` (jusqu'à 3 minutes pour démarrer), `livenessProbe` (redémarrage si le processus est bloqué) et `readinessProbe` (retrait du Service s'il n'est pas prêt). Les trois s'appuient sur `/actuator/health/liveness` et `/actuator/health/readiness`. Chaque conteneur a aussi des demandes et des limites de mémoire et de CPU.

## 4. Chaîne CI/CD (GitHub Actions)

Le workflow `.github/workflows/ci.yml` se déclenche à chaque push sur `Florian` et à chaque pull request. Il enchaîne trois jobs.

1. **`tests`.** Les tests Maven des 4 services (jetons 3.3, ZooKeeper 3.4, graphe, moniteur) tournent en parallèle, avec un vrai Kafka démarré comme conteneur de service. Les rapports Surefire sont conservés comme artefacts, même en cas d'échec.
2. **`manifestes`.** `docker compose config` valide le fichier Compose, et `kubeconform` valide les manifestes Kubernetes contre les schémas officiels.
3. **`images`.** Ce job ne démarre que si les deux premiers réussissent. Il construit les 3 images et, après un push, les publie sur `ghcr.io/william-smith91/philosophes-<service>` avec deux étiquettes : `latest` et le hash du commit.

Le déploiement automatique sur un cluster distant demanderait un job supplémentaire `kubectl apply`, avec un `KUBECONFIG` stocké en secret. Ici, le cluster est celui de Docker Desktop, local, donc le déploiement reste manuel (section 7).

## 5. Supervision et journalisation

1. **Métriques.** Chaque service expose `/actuator/prometheus` : mémoire JVM, threads, requêtes HTTP par URI et par code. Les philosophes exposent en plus `philosopher_meals_total`, `philosopher_violations_total`, `philosopher_lost_locks_total`, `philosopher_wait_avg_ms`, `philosopher_wait_max_ms`, `philosopher_eating` et `philosopher_zookeeper_connected`.
2. **Alertes.** Elles sont définies dans `deploy/prometheus/alerts.yml` et visibles dans l'onglet Alerts de Prometheus.

   | Alerte | Condition |
   |---|---|
   | `ServiceInjoignable` | Un service ne répond plus depuis 30 s |
   | `ExclusionMutuelleViolee` | Le garde-fou ZooKeeper a détecté une fourchette partagée |
   | `PhilosopheAffame` | Un philosophe n'a pas mangé depuis 3 minutes (blocage ou famine) |
   | `ZooKeeperDeconnecte` | Un philosophe a perdu sa connexion à ZooKeeper |
   | `WorkerEnErreur` | Un Worker renvoie des erreurs 5xx au Master |

3. **Journaux.** Dans les conteneurs, `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs` fait écrire à Spring Boot une ligne JSON par événement sur la sortie standard. On les lit avec `kubectl logs` ou `docker compose logs`, et un collecteur comme Loki ou ELK pourrait les centraliser sans changer le code. En local, hors conteneur, les journaux restent au format texte habituel.

## 6. Gestion des pannes

| Panne | Mécanisme |
|---|---|
| Un philosophe plante | Kubernetes recrée le pod avec le même nom, donc le même index. Ses fourchettes ont été libérées par l'expiration de sa session ZooKeeper (3.4) |
| Processus bloqué | La sonde de vivacité échoue et Kubernetes redémarre le conteneur |
| ZooKeeper indisponible | Les philosophes interrompent leur repas et attendent (`ZooKeeperDeconnecte`), puis reprennent seuls |
| Moniteur indisponible | Les événements publiés pendant la panne s'accumulent dans Kafka et sont lus au redémarrage |
| Worker indisponible ou lent | Le Master relance ou duplique ses tâches (partie 5) ; Kubernetes recrée le pod |
| Mémoire dépassée | Le conteneur est arrêté puis redémarré ; les limites protègent les autres services |

## 7. Mode d'emploi

Avant de commencer, arrêtez les services Java lancés à la main et l'ancienne pile Docker, qui occupent les mêmes ports :
```powershell
cd C:\Users\cytech\Projet-Java-EE-Philosophe
docker compose down
```

### Avec Docker Compose
```powershell
docker compose -f deploy/docker-compose.yml up -d --build
docker compose -f deploy/docker-compose.yml ps
```
La première construction prend plusieurs minutes. Les services sont accessibles sur :
1. Moniteur : http://localhost:8090
2. Master : http://localhost:8301/master/degree?nodes=200000&edges=1000000
3. Prometheus : http://localhost:9090/targets
4. Philosophes : http://localhost:8201/actuator/prometheus, et de même jusqu'à 8205

Journaux : `docker compose -f deploy/docker-compose.yml logs -f philo-0`
Arrêt : `docker compose -f deploy/docker-compose.yml down`

### Avec Kubernetes (Docker Desktop)

1. Dans Docker Desktop, allez dans Settings, Kubernetes, cochez « Enable Kubernetes », puis Apply. Si une méthode d'installation est proposée, choisissez kubeadm : le cluster utilise alors directement les images construites en local.
2. Construisez les images, si ce n'est pas déjà fait avec Compose : `docker compose -f deploy/docker-compose.yml build`
3. Arrêtez la pile Compose, qui occupe les ports 8090, 8301 et 9090 : `docker compose -f deploy/docker-compose.yml down`
4. Déployez, puis suivez le démarrage :
   ```powershell
   kubectl apply -f deploy/k8s/
   kubectl get pods -n philosophes -w
   ```
   Tous les pods doivent passer à `Running`, avec la colonne `READY` à `1/1`.
5. Ouvrez les mêmes adresses : http://localhost:8090, http://localhost:8301, http://localhost:9090
6. Journaux : `kubectl logs -n philosophes zk-philosopher-0 -f`
7. Suppression complète : `kubectl delete namespace philosophes`

Si des pods restent en `ErrImagePull` ou `ImagePullBackOff`, le cluster ne voit pas les images locales. Vérifiez qu'elles existent avec `docker images philosophes/*`, ou utilisez les images publiées par la CI en remplaçant `philosophes/...:latest` par `ghcr.io/william-smith91/philosophes-...:latest` dans les manifestes.

### Scénarios de panne à montrer

1. **Panne d'un philosophe.** `kubectl delete pod -n philosophes zk-philosopher-2`. Le pod est recréé, et les philosophes 1 et 3 continuent de manger.
2. **Panne de ZooKeeper.** `kubectl scale deployment zookeeper -n philosophes --replicas=0`. L'alerte `ZooKeeperDeconnecte` passe au rouge dans Prometheus. Ensuite, `--replicas=1` fait repartir les philosophes.
3. **Panne d'un Worker pendant un calcul.** Lancez http://localhost:8301/master/benchmark?nodes=500000&edges=2000000, puis supprimez le pod `graph-worker-1` pendant le calcul. Le résultat reste `verified: true`.
4. **Panne du moniteur.** `kubectl delete pod -n philosophes -l app=monitor`. Au redémarrage, le moniteur reprend la lecture de Kafka là où il s'était arrêté : les événements publiés pendant la panne ne sont pas perdus. En revanche, son état antérieur, gardé en mémoire, est perdu.

## Limites

1. **Données éphémères.** Kafka et ZooKeeper sont en un seul exemplaire, sans volume persistant. Leur perte efface les événements et les sessions. En production, on utiliserait 3 nœuds de chaque, avec des PersistentVolumeClaims.
2. **Nombres en dur.** Le nombre de philosophes (`PHILOSOPHER_COUNT` et `replicas`) et la liste des Workers (`WORKERS`) sont écrits dans les manifestes. Changer l'échelle demande de modifier les deux valeurs ensemble.
3. **Master unique.** Le Master du graphe reste un point unique de défaillance : Kubernetes le redémarre, mais un calcul en cours est perdu.
4. **Pas de tableau de bord graphique.** Prometheus et ses alertes suffisent à la supervision. Grafana pourrait s'y brancher sans modifier les services.
