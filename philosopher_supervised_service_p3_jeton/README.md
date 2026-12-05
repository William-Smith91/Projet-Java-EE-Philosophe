# Partie 3.3 : protocole distribué par jetons, sans superviseur

Dossier : `philosopher_supervised_service_p3_jeton`. Le tableau de bord est celui de `monitor_service_p3`.

## En bref

On supprime tout programme central. Les philosophes s'organisent seuls, en s'envoyant des messages.

Chaque fourchette est représentée par un **jeton**, un peu comme le bâton d'un relais : il n'en existe qu'un seul exemplaire, et celui qui le tient a le droit d'utiliser la fourchette. Au départ, le philosophe i tient le jeton de la fourchette i. Pour manger, un philosophe doit réunir les deux jetons dont il a besoin. Il les demande aux autres, qui les lui passent selon des règles de priorité équitables.

Comme un jeton n'existe qu'en un exemplaire, deux philosophes ne peuvent jamais utiliser la même fourchette en même temps.

## Le principe

```mermaid
sequenceDiagram
    participant P1 as Philosophe 1<br/>(a besoin des jetons 1 et 2)
    participant P2 as Philosophe 2<br/>(tient le jeton 2)
    participant Autres as Philosophes 0, 3, 4
    Note over P1: a faim, horloge = 7
    P1->>P2: demande (philosophe 1, horloge 7)
    P1->>Autres: même demande, diffusée à tous
    Note over P2: pense, ou sa propre demande<br/>est moins prioritaire
    P2->>P1: jeton 2 (transfert n°4)
    Note over P1: tient les jetons 1 et 2 : il mange
    P1->>P2: fin du repas (demande 7 terminée)
    P1->>Autres: fin du repas
    Note over P1: cède ses jetons<br/>aux demandes en attente
```

## Les règles du protocole

1. **Attribution des fourchettes.** Le philosophe i utilise les fourchettes i et i+1, la fourchette 0 servant aussi au philosophe 4. Au démarrage, il tient le jeton de sa fourchette i.
2. **Demande horodatée.** Quand il a faim, le philosophe envoie à tous les autres une demande qui contient son numéro et son **horloge de Lamport**. C'est un compteur qui avance à chaque événement et se recale sur les messages reçus : si un message arrive avec une horloge plus grande, on se met au-dessus. Il permet de dire quelle demande est la plus ancienne sans dépendre de l'heure des machines.
3. **Priorité.** La demande la plus ancienne passe en premier : la plus petite horloge, et en cas d'égalité le plus petit numéro de philosophe. C'est un ordre total, donc deux demandes ne sont jamais à égalité.
4. **Céder un jeton.** Un philosophe qui tient un jeton le donne à la demande la plus prioritaire qui en a besoin, sauf s'il est en train de manger, ou s'il a faim et que sa propre demande est plus prioritaire.
5. **Fin du repas.** Le philosophe prévient tout le monde que sa demande est terminée, puis cède ses jetons aux demandes en attente.

## Robustesse face au réseau

| Problème | Solution |
|---|---|
| Une demande se perd | Le philosophe affamé rediffuse sa demande toutes les secondes tant qu'il n'a pas ses jetons |
| Un jeton se perd en route | L'envoi d'un jeton est réessayé jusqu'à ce qu'il soit reçu : un jeton perdu serait une fourchette perdue pour toujours |
| Un jeton arrive deux fois | Chaque transfert porte un numéro croissant ; un numéro déjà vu est ignoré |
| Une vieille demande arrive après la fin du repas | Chaque philosophe retient la dernière demande terminée de chacun et ignore les demandes plus anciennes |
| Plusieurs messages arrivent en même temps | Tout l'état du philosophe est protégé par un seul verrou : les messages sont traités un par un |

## Pourquoi ni interblocage ni famine

1. **Pas d'interblocage.** Les demandes sont rangées dans un ordre total. La demande la plus ancienne de toutes est prioritaire partout : chaque détenteur de jeton finit par le lui céder, et elle mange. Il ne peut pas y avoir de cycle où chacun attend l'autre.
2. **Pas de famine.** Les horloges de Lamport ne font qu'augmenter. Une demande en attente finit donc par devenir la plus ancienne du système, et elle passe alors devant toutes les autres.

Ces deux propriétés sont observées par les tests, mais pas démontrées formellement (voir la partie 4).

## Ce que fait le code

| Fichier | Rôle |
|---|---|
| `TokenNode.java` | Le protocole lui-même : demandes, priorités, jetons, horloge de Lamport. Ne dépend ni de Spring ni du réseau, donc se teste seul |
| `HttpPeerNetwork.java` | L'envoi des messages en HTTP vers les autres philosophes, avec les nouvelles tentatives |
| `ProtocolController.java` | Les messages reçus : `POST /protocol/request`, `/protocol/token`, `/protocol/release`, et `GET /protocol/status` pour observer |
| `Philosopher.java` | Le cycle de vie et l'envoi des événements vers Kafka |

## Lancer

```powershell
docker compose up -d kafka zookeeper
cd monitor_service_p3; .\mvnw spring-boot:run
```

Puis, dans un second terminal, compilez une fois et lancez les 5 philosophes. Chacun doit connaître l'adresse de tous les autres, d'où les ports fixes 8101 à 8105 :

```powershell
cd philosopher_supervised_service_p3_jeton
.\mvnw package -DskipTests
foreach ($i in 0..4) { $port = 8101 + $i; Start-Process powershell -ArgumentList "-NoExit", "-Command", "cd '$PWD'; `$env:PHILOSOPHER_INDEX=$i; `$env:PORT=$port; java -jar target\philosopher_service-0.0.1-SNAPSHOT.jar" }
```

Pour observer :
1. http://localhost:8090 : le tableau de bord. Deux voisins ne mangent jamais en même temps.
2. http://localhost:8101/protocol/status, et de même jusqu'à 8105 : l'état, l'horloge, les jetons détenus et les demandes en attente de chaque philosophe.

## Ce qu'on en retient

1. **Points forts.** Il n'y a aucun point central. L'exclusion mutuelle tient même avec des messages perdus ou en double : un test la vérifie avec 30 % de pertes et 30 % de doublons.
2. **Limite 1 : un philosophe arrêté bloque ses voisins.** Le jeton qu'il détient disparaît avec lui. Personne ne peut le recréer sans risquer qu'il existe en deux exemplaires. Ce cas a été constaté en fermant la fenêtre d'un philosophe.
3. **Limite 2 : un philosophe redémarré recrée son jeton de départ**, alors que ce jeton peut exister ailleurs. Le protocole ne prévoit pas de reprise après redémarrage.
4. **Limite 3 : coût en messages.** Chaque repas envoie un message à tous les autres philosophes, donc le trafic grandit avec leur nombre.

La partie 3.4 traite la limite 1 avec un outil spécialisé, ZooKeeper.

Le test `TokenNodeTest.unTransfertEnDoublonEstIgnore` échoue : son scénario est mal construit, et le protocole n'est pas en cause. L'explication est dans [`PARTIE4_TESTS.md`](../docs/PARTIE4_TESTS.md).
