# TP 7 : cache de second niveau, problème N+1, JOIN FETCH et Entity Graph

**Étudiant :** Abderrahman Ghazouani. **Cours :** Hibernate & JPA (JEE).

## 1. Objectif

- **Mettre en évidence le problème N+1** sur la relation Auteur → Livres.
- **Le supprimer** avec `JOIN FETCH`, puis avec un **Entity Graph**.
- **Activer le cache de second niveau** (JCache + EhCache 3) et le **cache de requêtes**.
- **Mesurer** l'effet de chaque technique. On ne se contente pas de millisecondes, qui varient d'un lancement à l'autre : on compte le **nombre réel de requêtes SQL** et les **hits du cache**, grâce à `org.hibernate.stat.Statistics`.

## 2. Technologies

| Élément | Choix |
|---|---|
| Java / Maven | 17, `com.example:hibernate-cache-lab` |
| JPA / Hibernate | 2.2 et **5.6.15.Final** |
| Cache L2 | **`hibernate-jcache` 5.6.15** + **EhCache 3.10.8** (JSR-107) |
| Base / tests | H2 1.4.200 en mémoire, JUnit 5 |

### Corrections apportées à l'énoncé

1. **Dépendance du cache.** L'énoncé déclare `hibernate-ehcache`, qui sert à **EhCache 2** (`net.sf.ehcache`), mais il configure `JCacheRegionFactory` avec **EhCache 3**. Cette combinaison exige **`hibernate-jcache`**, qui est donc la dépendance utilisée ici.
2. **Version de JAXB.** EhCache 3.10 déclare `jaxb-runtime` avec un **intervalle de versions** `[2.2,3)`. Pour résoudre cet intervalle, Maven doit interroger d'anciens dépôts `http://maven.java.net`, qui sont bloqués, et la synchronisation échoue. Je fixe donc la version (2.3.1, celle de Hibernate) avec une exclusion et `dependencyManagement`. De même, `cache-api` est fixé en 1.1.0, la version qu'attend EhCache 3.
3. **Noms des régions de cache.** Les noms `org.hibernate.cache.spi.UpdateTimestampsCache` et `QueryResultsCache` de l'énoncé datent de Hibernate 5.2. Depuis la 5.3, les régions s'appellent `default-update-timestamps-region` et `default-query-results-region`. J'ai aussi ajouté la région de la **collection** `com.example.model.Auteur.livres`.
4. **Le cache L2 ne sert pas les requêtes JPQL.** Relancer `SELECT a FROM Auteur a JOIN FETCH a.livres`, comme dans l'énoncé, ré-exécute toujours le SQL. Le cache d'**entités** ne sert que `em.find()` et la navigation. Pour une requête, il faut le **cache de requêtes**, activé avec le hint `org.hibernate.cacheable` ; c'est démontré au scénario 5.
5. **`@PersistenceContext` hors serveur JEE.** Hors d'un serveur JEE, rien n'injecte l'`EntityManager`. Les services reçoivent donc l'`EntityManagerFactory` par leur constructeur.

## 3. Configuration

**`persistence.xml` :**

```xml
<shared-cache-mode>ENABLE_SELECTIVE</shared-cache-mode>
<property name="hibernate.cache.use_second_level_cache" value="true"/>
<property name="hibernate.cache.region.factory_class" value="org.hibernate.cache.jcache.JCacheRegionFactory"/>
<property name="hibernate.javax.cache.provider" value="org.ehcache.jsr107.EhcacheCachingProvider"/>
<property name="hibernate.javax.cache.uri" value="ehcache.xml"/>
<property name="hibernate.cache.use_query_cache" value="true"/>
<property name="hibernate.generate_statistics" value="true"/>
```

**`ehcache.xml`** déclare les régions `com.example.model.Auteur`, `com.example.model.Livre` et `com.example.model.Auteur.livres` (taille de tas 1000, durée de vie 60 min), plus les deux régions du cache de requêtes.

**Entités :**

![Auteur : @Cacheable, @Cache READ_WRITE, @NamedEntityGraph](screenshots/01-entite-auteur-cache-entitygraph.jpg)

## 4. Scénarios et résultats

Chaque scénario s'exécute dans un **nouvel `EntityManager`** (cache de premier niveau vide). Les données sont 10 auteurs × 5 livres.

| # | Scénario | Requêtes SQL | Hits du cache L2 | Explication |
|---|---|---|---|---|
| 1 | `SELECT a FROM Auteur a` puis `getLivres()` | **11** | 0 | **N+1** : 1 requête pour les auteurs + 10 (une par auteur) pour les livres |
| 2 | `SELECT DISTINCT a FROM Auteur a JOIN FETCH a.livres` | **1** | 0 | Une seule jointure ; `DISTINCT` évite d'avoir 50 « auteurs » en double |
| 3 | Entity Graph `Auteur.livres` (hint `javax.persistence.fetchgraph`) | **1** | 0 | Même effet, sans toucher au JPQL |
| 4a | `em.find()` × 10, cache vide | 20 | 0 | 10 auteurs + 10 collections lus en base, puis **mis en cache** |
| 4b | `em.find()` × 10, nouvel EM | **0** | **70** | Tout vient du cache L2 : 10 auteurs + 10 collections + 50 livres |
| 5a | JPQL rejouée **sans** cache de requêtes | 1 | 60 | La requête repart en base ; les collections viennent du cache |
| 5b | JPQL `cacheable`, 1re exécution | 11 | 0 | Le résultat (une liste d'ids) entre dans le cache de requêtes |
| 5c | JPQL `cacheable`, 2e exécution | **0** | **70** | Hit du **cache de requêtes**, puis entités lues dans le cache L2 |

![Résultats](screenshots/04-resultats-statistics.jpg)

**Problème N+1, observé dans les logs SQL :** 1 `select ... from auteurs`, puis 10 `select ... from livres where auteur_id=?`.

![N+1](screenshots/02-sql-probleme-n-plus-1.jpg)

**Avec JOIN FETCH et l'Entity Graph :** une seule requête, et les métriques de session indiquent « 1 JDBC statements ».

![JOIN FETCH / Entity Graph](screenshots/03-sql-join-fetch-entity-graph.jpg)

### Un piège rencontré

Pour remettre le cache à zéro entre deux mesures, j'ai d'abord utilisé `emf.getCache().evictAll()`, de l'API JPA. Ce n'était pas suffisant : cette méthode vide les **entités** mais **pas les régions de collections**. Hibernate trouvait alors dans le cache les listes d'ids des livres, et allait chercher **chaque livre un par un** (60 requêtes au lieu de 20). On utilise donc `sessionFactory.getCache().evictAllRegions()`, qui vide entités, collections et requêtes.

## 5. Tests JUnit (6/6)

| Test | Ce qui est vérifié |
|---|---|
| `sansOptimisation_problemeNPlus1` | 11 requêtes pour 10 auteurs et 50 livres |
| `joinFetch_uneSeuleRequeteSansDoublons` | 1 requête, 10 auteurs (sans doublons) |
| `entityGraph_uneSeuleRequete` | 1 requête |
| `cacheL2_laDeuxiemeLectureNeTouchePasLaBase` | 0 requête et au moins 70 hits à la 2e lecture |
| `queryCache_evitesLaRequeteJpql` | 0 requête et 1 hit du cache de requêtes à la 2e exécution |
| `readWrite_uneModificationEstVisibleApresMiseEnCache` | `READ_WRITE` : un renommage reste cohérent avec le cache |

![Tests Maven](screenshots/05-tests-maven.jpg)

## 6. Lancer le projet

```bash
mvn clean test
mvn compile exec:java      # com.example.App
```

## 7. Résumé pour le QCM

- **Cache de premier niveau** : c'est le contexte de persistance, propre à **un** `EntityManager`/`Session`. Il est toujours actif ; un même `find()` dans le même EM ne relance pas de SQL.
- **Cache de second niveau** : il est **partagé** entre tous les `EntityManager` d'une même factory. Il est **optionnel** : il faut activer `use_second_level_cache`, configurer un fournisseur (JCache/EhCache, Infinispan…) et annoter les entités avec `@Cacheable` / `@Cache`.
- **Ce que contient le cache L2** : l'état « déshydraté » des entités, indexé par leur **id**. Les **collections** ne sont mises en cache que si on les annote avec `@Cache` (le cache stocke alors les ids des éléments).
- **Stratégies** :
  - `READ_ONLY` : données qui ne changent jamais ; c'est la plus rapide ;
  - `NONSTRICT_READ_WRITE` : de rares mises à jour, avec une petite fenêtre d'incohérence possible ;
  - `READ_WRITE` : cohérente, grâce à des verrous souples ;
  - `TRANSACTIONAL` : nécessite JTA.
- **`shared-cache-mode`** : `ALL`, `NONE`, `ENABLE_SELECTIVE` (seules les entités `@Cacheable`), `DISABLE_SELECTIVE` ou `UNSPECIFIED`.
- **Cache de requêtes** : il stocke les **ids** des résultats d'une requête. Il faut `use_query_cache=true` et le hint `org.hibernate.cacheable`. Il est invalidé dès qu'une table concernée est modifiée, d'après la région des horodatages de mise à jour. Il n'est utile **qu'avec** le cache d'entités.
- **Problème N+1** : une requête pour charger N entités, puis une requête par entité pour charger une association LAZY. On le corrige avec :
  - **`JOIN FETCH`** : jointure explicite en JPQL, avec `DISTINCT` pour éviter les doublons de la racine ;
  - un **Entity Graph** : `@NamedEntityGraph` + hint `javax.persistence.fetchgraph` (seuls les attributs du graphe sont chargés en EAGER) ou `loadgraph` (le graphe s'ajoute aux règles de chargement définies) ;
  - `@BatchSize` ou `hibernate.default_batch_fetch_size`, qui charge par lots avec `IN (...)`.
- **Attention :** `JOIN FETCH` sur une collection combiné à `setMaxResults` fait paginer **en mémoire** (avertissement HHH000104). Et on ne peut pas faire `JOIN FETCH` sur deux `List` à la fois (`MultipleBagFetchException`).
- **Mesurer** : `hibernate.generate_statistics=true`, puis `Statistics` donne `getPrepareStatementCount()`, `getSecondLevelCacheHitCount()`, `getSecondLevelCacheMissCount()` et `getQueryCacheHitCount()`.
- **Vider le cache** : `emf.getCache().evict(...)` / `evictAll()` côté JPA, ou `sessionFactory.getCache().evictAllRegions()` côté Hibernate, qui inclut les collections et les requêtes.
