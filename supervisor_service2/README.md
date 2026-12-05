# Partie 2 : philosophes sous la supervision d'un superviseur naïf

Dossiers : `supervisor_service2` (le superviseur), `philosopher_supervised_service2` (le philosophe) et `monitor_service2` (le tableau de bord, identique à celui de la partie 1, avec un titre réglable).

## En bref

Les fourchettes sont maintenant partagées : 5 philosophes pour 5 fourchettes, chacun a besoin de la sienne et de celle de son voisin. Un programme central, le **superviseur**, garde la liste des fourchettes libres et prises. Pour manger, un philosophe lui demande d'abord sa première fourchette, puis la seconde.

Le superviseur est volontairement **naïf** : il ne fait aucune vérification d'ensemble. Il donne une fourchette si elle a l'air libre, et accepte qu'on la lui rende. Le but de cette partie est de montrer, par des tests, pourquoi cela ne suffit pas.

## Le principe

```mermaid
sequenceDiagram
    participant P as Philosophe 1
    participant S as Superviseur
    P->>S: GET /forks/1 : la fourchette 1 est-elle libre ?
    S-->>P: oui
    P->>S: POST /forks/1/take : je la prends
    S-->>P: accordé
    Note over P: attend 1 s avant la seconde demande
    P->>S: GET /forks/2, puis POST /forks/2/take
    S-->>P: refusé (prise par le philosophe 2)
    Note over P: redemande toutes les 100 ms<br/>(attente active)
    P->>S: ... accordé
    Note over P: mange
    P->>S: POST /forks/1/release, POST /forks/2/release
```

Le philosophe n°i utilise les fourchettes i et i+1, la fourchette 0 servant aussi au philosophe 4. Il demande d'abord la sienne, attend une seconde, puis demande celle de son voisin. Tant qu'une fourchette est prise, il redemande toutes les 100 ms.

## Les trois failles, démontrées par des tests

Les tests sont dans `supervisor_service2/src/test/java/.../ForkTableTest.java`. Chacun reproduit une faille de façon automatique.

| Faille | Ce qui se passe | Test |
|---|---|---|
| **Course critique** | Le superviseur vérifie que la fourchette est libre, puis la marque comme prise, en deux temps. Si deux philosophes demandent la même fourchette au même instant, les deux voient « libre » et les deux la reçoivent | `faille_laMemeFourchetteEstAttribueeAPlusieursPhilosophes` : 8 demandes simultanées, plusieurs sont accordées |
| **Libération par n'importe qui** | Le superviseur ne vérifie pas qui rend la fourchette. Un philosophe peut rendre celle d'un autre, qui croit encore la tenir | `faille_nImporteQuiPeutLibererLaFourchetteDunAutre` |
| **Interblocage** | Si les 5 philosophes prennent leur première fourchette en même temps, chacun attend ensuite celle de son voisin, qui ne sera jamais rendue : plus personne ne mange | `faille_interblocageQuandChacunTientSaPremiereFourchette` : aucun repas en 500 ms |

Pour rendre la course critique visible pendant une démonstration, le superviseur a un réglage `check-to-act-delay-ms` : une pause artificielle entre « vérifier » et « marquer comme prise ».

## Ce que fait le code

| Fichier | Rôle |
|---|---|
| `supervisor_service2/.../ForkTable.java` | La table des fourchettes, sans verrou ni contrôle (les failles y sont commentées) |
| `supervisor_service2/.../ForkController.java` | L'interface HTTP : `GET /forks`, `GET /forks/{id}`, `POST /forks/{id}/take`, `POST /forks/{id}/release`, `GET /forks/stats` |
| `philosopher_supervised_service2/.../SupervisorClient.java` | Les appels HTTP du philosophe vers le superviseur |
| `philosopher_supervised_service2/.../Philosopher.java` | Le cycle de vie, avec l'obtention des deux fourchettes l'une après l'autre |

## Lancer

```powershell
docker compose up -d kafka zookeeper
cd supervisor_service2; .\mvnw spring-boot:run
cd monitor_service2; .\mvnw spring-boot:run
cd philosopher_supervised_service2; $env:PHILOSOPHER_INDEX=0; .\mvnw spring-boot:run
```

Lancez la dernière commande dans 5 terminaux, avec `PHILOSOPHER_INDEX` valant 0, 1, 2, 3 puis 4. Pour voir la course critique, démarrez le superviseur avec une pause entre vérification et écriture :

```powershell
.\mvnw spring-boot:run "-Dspring-boot.run.arguments=--supervisor.check-to-act-delay-ms=50"
```

Pour observer :
1. http://localhost:8090 : le tableau de bord.
2. http://localhost:8095/forks : qui tient quelle fourchette.
3. http://localhost:8095/forks/stats : nombre de demandes, accordées et refusées. On y voit le coût de l'attente active.

Pour lancer les tests des failles :

```powershell
cd supervisor_service2; .\mvnw test
```

## Ce qu'on en retient

Un superviseur central ne suffit pas s'il traite les demandes une par une, sans vue d'ensemble ni protection contre les demandes simultanées. La partie 3 corrige ces défauts, d'abord avec un verrou, puis sans aucun superviseur.

Le dossier `philosopher_service2` est une copie à l'identique du philosophe de la partie 1 : il ne contacte pas le superviseur.
