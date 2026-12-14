package com.example.service;

import com.example.model.Auteur;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

import javax.persistence.EntityGraph;
import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import java.util.List;
import java.util.function.Function;

/**
 * Chaque scenario s'execute dans un NOUVEL EntityManager (cache de 1er niveau vide),
 * on compte les requetes SQL et les hits du cache L2 avec org.hibernate.stat.Statistics.
 */
public class PerformanceTestService {

    private final EntityManagerFactory emf;
    private final Statistics stats;

    public PerformanceTestService(EntityManagerFactory emf) {
        this.emf = emf;
        this.stats = emf.unwrap(SessionFactory.class).getStatistics();
        this.stats.setStatisticsEnabled(true);
    }

    private Mesure mesurer(String scenario, Function<EntityManager, List<Auteur>> lecture) {
        stats.clear();
        long debut = System.nanoTime();
        EntityManager em = emf.createEntityManager();
        int nbAuteurs;
        int nbLivres = 0;
        try {
            List<Auteur> auteurs = lecture.apply(em);
            nbAuteurs = auteurs.size();
            for (Auteur auteur : auteurs) {
                nbLivres += auteur.getLivres().size();   // acces aux livres (declenche le LAZY si besoin)
            }
        } finally {
            em.close();
        }
        long duree = (System.nanoTime() - debut) / 1_000_000;
        return new Mesure(scenario, duree, stats.getPrepareStatementCount(),
                stats.getSecondLevelCacheHitCount(), stats.getSecondLevelCacheMissCount(),
                stats.getQueryCacheHitCount(), nbAuteurs, nbLivres);
    }

    /**
     * emf.getCache().evictAll() (API JPA) vide les entites mais PAS les regions de collections :
     * Hibernate retrouverait alors les listes d'ids des livres dans le cache et chargerait chaque
     * livre un par un (piege classique). evictAllRegions() vide reellement tout le cache L2.
     */
    public void viderCacheL2() {
        emf.unwrap(SessionFactory.class).getCache().evictAllRegions();
    }

    /** Etape 7 : SELECT a FROM Auteur a puis acces LAZY a chaque collection -> 1 + N requetes. */
    public Mesure testPerformanceSansCache() {
        viderCacheL2();
        return mesurer("1. Sans optimisation (N+1)",
                em -> em.createQuery("SELECT a FROM Auteur a", Auteur.class).getResultList());
    }

    /** Etape 8 : JOIN FETCH -> 1 seule requete. DISTINCT evite les doublons d'auteurs. */
    public Mesure testPerformanceAvecJoinFetch() {
        viderCacheL2();
        return mesurer("2. JOIN FETCH",
                em -> em.createQuery("SELECT DISTINCT a FROM Auteur a JOIN FETCH a.livres", Auteur.class)
                        .setHint("hibernate.query.passDistinctThrough", false)   // DISTINCT cote Java seulement
                        .getResultList());
    }

    /** Etape 9 : Entity Graph declaratif, la requete JPQL reste "SELECT a FROM Auteur a". */
    public Mesure testPerformanceAvecEntityGraph() {
        viderCacheL2();
        return mesurer("3. Entity Graph (fetchgraph Auteur.livres)", em -> {
            EntityGraph<?> graph = em.getEntityGraph("Auteur.livres");
            return em.createQuery("SELECT DISTINCT a FROM Auteur a", Auteur.class)
                    .setHint("javax.persistence.fetchgraph", graph)
                    .setHint("hibernate.query.passDistinctThrough", false)
                    .getResultList();
        });
    }

    /** Etape 10 : em.find() sur les 10 auteurs, 2 fois dans 2 EntityManagers differents. */
    public Mesure[] testPerformanceAvecCache(List<Long> idsAuteurs) {
        viderCacheL2();
        Function<EntityManager, List<Auteur>> parFind =
                em -> idsAuteurs.stream().map(id -> em.find(Auteur.class, id)).toList();
        Mesure lecture1 = mesurer("4a. Cache L2 - lecture 1 (em.find, cache vide)", parFind);
        Mesure lecture2 = mesurer("4b. Cache L2 - lecture 2 (em.find, nouvel EM)", parFind);
        return new Mesure[]{lecture1, lecture2};
    }

    /**
     * Le cache L2 d'ENTITES ne sert pas les requetes JPQL : la requete est re-executee.
     * Il faut le cache de REQUETES (hint org.hibernate.cacheable) pour eviter le SQL.
     */
    public Mesure[] testQueryCache() {
        viderCacheL2();
        Function<EntityManager, List<Auteur>> jpqlSansQueryCache =
                em -> em.createQuery("SELECT a FROM Auteur a ORDER BY a.id", Auteur.class).getResultList();
        mesurer("(prechauffage)", jpqlSansQueryCache);
        Mesure jpqlRejouee = mesurer("5a. JPQL rejouee SANS query cache", jpqlSansQueryCache);

        viderCacheL2();
        Function<EntityManager, List<Auteur>> jpqlCacheable =
                em -> em.createQuery("SELECT a FROM Auteur a ORDER BY a.id", Auteur.class)
                        .setHint("org.hibernate.cacheable", true)
                        .getResultList();
        Mesure q1 = mesurer("5b. JPQL cacheable - execution 1", jpqlCacheable);
        Mesure q2 = mesurer("5c. JPQL cacheable - execution 2", jpqlCacheable);
        return new Mesure[]{jpqlRejouee, q1, q2};
    }

    public List<Long> idsAuteurs() {
        EntityManager em = emf.createEntityManager();
        try {
            return em.createQuery("SELECT a.id FROM Auteur a ORDER BY a.id", Long.class).getResultList();
        } finally {
            em.close();
        }
    }
}
