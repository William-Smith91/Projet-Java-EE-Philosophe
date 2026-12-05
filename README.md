# Dîner des philosophes en microservices

## Prérequis

Avant de lancer les services Java de chaque partie :

1. Ouvrir **Docker Desktop**.
2. Démarrer Kafka et ZooKeeper avec le fichier `docker-compose.yml` de la racine, depuis PowerShell :

   ```powershell
   docker compose up -d
   ```

3. Lancer ensuite les services Java de la partie concernée (voir ci-dessous), chacun dans son propre terminal, avec `.\mvnw spring-boot:run` dans son dossier.

**Important :** les services doivent être lancés **dans l'ordre où ils apparaissent** dans chaque liste ci-dessous.

---

## Partie 1

1. `monitor_service`
2. `philosopher_service`, une fois par philosophe, avec un nom différent : `$env:PHILOSOPHER_ID="platon"`

## Partie 2

1. `supervisor_service2`
2. `monitor_service2`
3. `philosopher_supervised_service2`, dans 5 terminaux, avec `$env:PHILOSOPHER_INDEX` valant 0, 1, 2, 3 puis 4

## Partie 3

### 3.1 et 3.2

1. `supervisor_service_p3` (absent du dépôt pour l'instant)
2. `monitor_service_p3`
3. `philosopher_supervised_service_p3`, dans 5 terminaux, avec `$env:PHILOSOPHER_INDEX` valant 0 à 4

### 3.3

1. `monitor_service_p3`
2. `philosopher_supervised_service_p3_jeton` : les 5 philosophes se lancent d'un coup, sur les ports 8101 à 8105 (commande dans son README)

### 3.4

1. `monitor_service_p3`
2. `philosopher_zk_service` : les 5 philosophes se lancent d'un coup, sur les ports 8201 à 8205 (commande dans son README)

## Partie 4 : tests

Les tests se lancent dans le dossier de chaque service, sans démarrer les services :

```powershell
cd philosopher_zk_service
.\mvnw test
```

Pour la partie 3.3, un test est exclu :

```powershell
cd philosopher_supervised_service_p3_jeton
.\mvnw test "-Dtest=*Test*,!TokenNodeTest#unTransfertEnDoublonEstIgnore"
```

La stratégie de tests et les résultats sont dans `docs/PARTIE4_TESTS.md`. La liste des tests essentiels est dans `docs/tests/README.md`.

## Partie 5 : Master et Workers

1. `philosopher_graph_service` : 5 instances, le Master sur le port 8301 et 4 Workers sur les ports 8302 à 8305 (commande dans son README)

Le service ne dépend ni de Kafka ni de ZooKeeper. Exemple de calcul : http://localhost:8301/master/degree?nodes=200000&edges=1000000

## Partie 6 : déploiement

Arrêter d'abord les services Java lancés à la main et la pile de la racine (`docker compose down`), qui occupent les mêmes ports.

Avec Docker Compose :

```powershell
docker compose -f deploy/docker-compose.yml up -d --build
```

Avec Kubernetes (Docker Desktop, Kubernetes activé) :

```powershell
kubectl apply -f deploy/k8s/
```

Adresses :

1. Moniteur : http://localhost:8090
2. Master : http://localhost:8301
3. Prometheus : http://localhost:9090

Le détail est dans `deploy/README.md`.

## Documents

1. Rapport technique : `docs/rapport/rapport.tex`
2. Tests : `docs/PARTIE4_TESTS.md` et `docs/tests/`
