# Dîner des philosophes – Microservices

# Prérequis

Avant de lancer les fichiers Java de chaque partie :

1. Ouvrir **Docker Desktop**.
2. Lancer le fichier `docker-compose.yml` depuis PowerShell :

   ```powershell
   docker-compose up -d
   ```

3. Lancer ensuite les services Java de la partie concernée (voir ci-dessous).

> ⚠️ **Important :** pour que les microservices fonctionnent correctement, les fichiers doivent être lancés **dans l'ordre où ils apparaissent** dans chaque liste ci-dessous.

---

## Partie 1

- `monitor_service`
- `philosopher_service`

## Partie 2

### 2.1
- `supervised_service2`
- `monitor_service2`
- `philosopher_service2`

### 2.2
- `supervised_service2`
- `monitor_service2`
- `philosopher_supervised_service2`

## Partie 3

### 3.1 et 3.2
- `supervisor_service_p3`
- `monitor_service_p3`
- `philosopher_service_p3`

### 3.3
- `monitor_service_p3`
- `philosopher_supervised_service_p3_jeton`

### 3.4
- `monitor_service_p3`
- `philosopher_zk_service`
