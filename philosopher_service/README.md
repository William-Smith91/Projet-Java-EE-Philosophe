# Partie 1 : les philosophes gâtés

Dossiers : `philosopher_service` (le philosophe) et `monitor_service` (le tableau de bord).

## En bref

On installe le décor avant d'introduire la moindre difficulté. Chaque philosophe est un petit programme qui tourne en boucle : il pense, il a faim, il mange, puis recommence. Ici, les philosophes sont « gâtés » : chacun a ses propres fourchettes et personne ne partage rien. Ils peuvent donc tous manger en même temps.

À chaque changement d'état, le philosophe envoie un message à un service de messagerie, Kafka. Un autre programme, le moniteur, lit ces messages et affiche un tableau de bord. On peut ainsi suivre ce que fait chaque philosophe, et lancer autant de philosophes qu'on veut.

## Le principe

```mermaid
sequenceDiagram
    participant P as Philosophe
    participant K as Kafka (topic philosopher-events)
    participant M as Moniteur
    loop sans fin
        Note over P: pense 2 à 6 s
        P->>K: HUNGRY (horloge 1)
        Note over P: a faim jusqu'à 3 s
        P->>K: EATING (horloge 2)
        Note over P: mange 1 à 4 s
        P->>K: DONE (horloge 3)
    end
    K->>M: lit les événements, à son rythme
    Note over M: trie par horloge logique,<br/>affiche le tableau de bord
```

1. **Trois événements.** Chaque cycle produit `HUNGRY` (il a faim), `EATING` (il mange) et `DONE` (il a fini, il retourne penser). Les durées sont tirées au hasard.
2. **Horloge logique.** Chaque événement porte un numéro qui augmente de 1 à chaque fois : 1, 2, 3, et ainsi de suite. C'est un compteur propre à chaque philosophe. Le moniteur s'en sert pour remettre les événements dans le bon ordre, même s'ils arrivent dans le désordre. Il ne se fie pas à l'heure de chaque machine, qui peut être décalée. Les horloges de deux philosophes différents ne se comparent pas entre elles.
3. **Kafka.** Les philosophes ne connaissent pas le moniteur : ils déposent leurs messages dans Kafka, qui les conserve. Le moniteur peut donc être lancé avant, après, ou redémarré, sans gêner les philosophes.

## Ce que fait le code

| Fichier | Rôle |
|---|---|
| `philosopher_service/.../Philosopher.java` | La boucle de vie (penser, avoir faim, manger, reprendre la pensée) et l'envoi des événements |
| `philosopher_service/.../PhilosopherEvent.java` | Le contenu d'un message : identifiant, type, horloge logique, heure réelle |
| `monitor_service/.../EventConsumer.java` | Lit les messages dans Kafka |
| `monitor_service/.../EventStore.java` | Range les événements de chaque philosophe, triés par horloge logique |
| `monitor_service/.../DashboardController.java` | Pages web : tableau général (`/`) et historique d'un philosophe (`/philosophers/{id}`) |

Chaque philosophe démarre sur un port choisi au hasard. On peut en lancer autant qu'on veut sur la même machine, sans conflit.

## Lancer

Ouvrez un terminal par ligne, depuis la racine du dépôt :

```powershell
docker compose up -d kafka zookeeper
cd monitor_service; .\mvnw spring-boot:run
cd philosopher_service; $env:PHILOSOPHER_ID="platon"; .\mvnw spring-boot:run
cd philosopher_service; $env:PHILOSOPHER_ID="kant"; .\mvnw spring-boot:run
```

Le tableau de bord est sur http://localhost:8090. Cliquez sur un nom pour voir l'historique de ce philosophe.

## Ce qu'on observe

1. Les philosophes passent par HUNGRY, EATING et DONE, et leur horloge logique augmente à chaque événement.
2. Plusieurs philosophes peuvent manger en même temps, puisque rien n'est partagé.
3. Le nombre de repas augmente régulièrement pour chacun.

## Ce qui manque encore

Les philosophes ne partagent rien, donc il n'y a ni conflit, ni attente, ni risque. Les parties suivantes introduisent les fourchettes partagées, et avec elles les vrais problèmes.

Les dossiers `philosopher_service2` et `philosopher_service_p3` sont des copies à l'identique de `philosopher_service`.
