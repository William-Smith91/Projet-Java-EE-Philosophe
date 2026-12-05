# Parties 3.1 et 3.2 : section critique, sans puis avec verrou

Dossiers : `philosopher_supervised_service_p3` (le philosophe) et `monitor_service_p3` (le tableau de bord). Le superviseur de cette partie, `supervisor_service_p3`, n'est pas encore dans le dépôt (voir « État actuel »).

## En bref

On corrige deux défauts de la partie 2.

1. **Tout ou rien.** Le philosophe ne demande plus ses fourchettes une par une : il demande **les deux d'un coup**. Le superviseur les lui donne toutes les deux, ou aucune. Un philosophe ne tient donc jamais une seule fourchette en attendant l'autre, ce qui supprime l'interblocage de la partie 2.
2. **Demandes simultanées.** Un serveur web traite plusieurs requêtes en même temps, chacune dans son propre fil d'exécution (thread). Si deux philosophes demandent en même temps des fourchettes qui se chevauchent, les deux traitements peuvent s'entremêler. La partie 3.1 montre ce problème. La partie 3.2 le corrige avec un **verrou**, qui oblige les traitements à passer un par un.

## Le principe

```mermaid
flowchart TD
    A[Le philosophe i demande<br/>les fourchettes i et i+1] --> L{{Verrou : un seul<br/>traitement à la fois}}
    L --> B{Les deux sont-elles libres ?}
    B -- oui --> C[Réserver les deux<br/>pour le philosophe i]
    B -- non --> D[Refuser]
    C --> U{{Libérer le verrou}}
    D --> U
    U --> E[Réponse au philosophe]
```

**Section critique.** On appelle ainsi le passage « vérifier que les deux fourchettes sont libres, puis les réserver ». Il lit et modifie une donnée partagée, l'état des fourchettes.

1. **Sans verrou (3.1).** Deux threads peuvent tous deux lire « libre » avant que l'un n'ait écrit « pris ». La même fourchette est alors donnée à deux philosophes, comme en partie 2.
2. **Avec verrou (3.2).** Le verrou (`synchronized` ou `ReentrantLock` en Java) garantit qu'un seul thread exécute la section critique à la fois. Lire puis réserver devient une opération indivisible.

## Ce que fait le code du philosophe

Le fichier `philosopher_supervised_service_p3/.../SupervisorClient.java` appelle deux points d'entrée :

| Appel | Signification |
|---|---|
| `POST /forks/take-both?first=i&second=j&philosopher=…` | « Je veux les fourchettes i et j ». La réponse est `true` (les deux accordées) ou `false` (aucune) |
| `POST /forks/release-both?first=i&second=j&philosopher=…` | « Je rends les deux » |

Dans `Philosopher.java`, quand le philosophe a faim, il redemande ses deux fourchettes toutes les 100 ms jusqu'à les obtenir. Après le repas, il les rend. Si le superviseur est injoignable, il réessaie au lieu de s'arrêter.

## État actuel

Le philosophe est écrit, mais le superviseur qui répond à `take-both` et `release-both` (`supervisor_service_p3`) n'a pas été envoyé sur le dépôt. Le superviseur de la partie 2, `supervisor_service2`, ne connaît pas ces deux points d'entrée. En l'état, cette partie ne peut donc pas être lancée de bout en bout. Pour la compléter, il suffit d'ajouter au superviseur de la partie 2 :

1. une méthode `takeBoth(i, j, philosophe)`, dont le corps vérifie et réserve les deux fourchettes, en version sans verrou (3.1) puis avec verrou (3.2) ;
2. une méthode `releaseBoth(i, j, philosophe)`, qui ne libère que les fourchettes réellement tenues par ce philosophe. Cela corrige aussi la deuxième faille de la partie 2.

## Ce qu'on en retient

1. **Ce qui est corrigé.** Demander tout ou rien supprime l'interblocage, et le verrou supprime la course critique.
2. **Ce qui reste.** Il n'y a pas de file d'attente : un philosophe malchanceux peut voir ses voisins obtenir les fourchettes à chaque fois, c'est la famine. L'attente active (redemander toutes les 100 ms) charge aussi inutilement le superviseur. Enfin, le superviseur reste un point unique : s'il tombe, plus personne ne mange.

La partie 3.3 supprime le superviseur central.

Le dossier `philosopher_service_p3` est une copie à l'identique du philosophe de la partie 1.
