# ADR 0001 : format de données prêt pour la sync, sans sync en v1

Statut : accepté (2026-12-29)

## Contexte
La v1 est 100 % locale : pas de compte, pas de serveur. Une sync via Google Drive est prévue
après la v1. Changer le format de stockage après coup coûterait cher (migration de toutes les
notes), donc le format de la v1 doit déjà permettre de fusionner deux copies d'un même carnet.

## Décision
La v1 **n'implémente aucune sync et aucun appel à Google Drive**. Le modèle de données respecte
dès le départ ces règles :

1. **Identifiants globaux** : chaque carnet, page, trait et ressource a un UUID généré sur
   l'appareil. Jamais d'ID auto-incrémenté comme identité métier (Room peut en avoir un en
   interne, mais il ne sort jamais de la base).
2. **Traits immuables** : un trait n'est jamais modifié après sa création. Gommer, déplacer ou
   recolorer = supprimer le trait et en créer un ou plusieurs nouveaux (une gomme partielle coupe
   le trait en morceaux).
3. **Suppression douce** : on ne supprime rien physiquement. Chaque entité a `deletedAt`
   (pierre tombale). Une purge pourra venir plus tard, une fois la sync en place.
4. **Horodatage** : chaque entité porte `createdAt`, `updatedAt` et `deviceId`. Ça permet de
   résoudre les conflits (dernier écrit gagne pour les métadonnées, union des traits pour l'encre).
5. **Coordonnées en unités de page**, indépendantes de la densité et de la taille de l'écran
   (pas de pixels écran).
6. **Ordre stable** : l'ordre des pages et l'ordre d'empilement des traits utilisent un index
   fractionnaire (chaîne triable), pas une position entière qu'il faudrait renuméroter.
7. **Granularité fichier = une page** : les traits d'une page sont sérialisés dans un fichier
   (protobuf) qui porte un `schemaVersion`. Room garde les métadonnées (carnets, pages, ordre).
   Une page = une unité de sync et de conflit.
8. **Ressources par contenu** : PDF et images sont stockés sous le nom de leur hash
   (SHA-256), donc sans doublon et sans conflit de nom.
9. **Aucun chemin absolu** dans les données : uniquement des IDs et des hash.

## Conséquences
- Un peu plus de travail en v1 (UUID, pierres tombales, index fractionnaires), mais pas de
  migration au moment d'ajouter la sync.
- La fusion de deux versions d'une page = union des traits, moins ceux qui ont une pierre
  tombale. Pas d'algorithme de fusion complexe.
- Le stockage grossit avec les pierres tombales : acceptable en v1, à purger plus tard.
- Hors v1 : authentification Google, API Drive, résolution de conflits, écran de sync.
