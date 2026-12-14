package com.example;

import com.example.model.Auteur;
import com.example.service.DataInitService;
import com.example.service.Mesure;
import com.example.service.PerformanceTestService;
import org.junit.jupiter.api.*;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.Persistence;

import static org.junit.jupiter.api.Assertions.*;

class PerformanceCacheTest {

    static EntityManagerFactory emf;
    static PerformanceTestService perf;

    @BeforeAll
    static void init() {
        System.setProperty("net.bytebuddy.experimental", "true");
        emf = Persistence.createEntityManagerFactory("hibernate-cache-pu");
        new DataInitService(emf).initData();
        perf = new PerformanceTestService(emf);
    }

    @AfterAll
    static void close() {
        emf.close();
    }

    @Test
    void sansOptimisation_problemeNPlus1() {
        Mesure m = perf.testPerformanceSansCache();
        assertEquals(10, m.auteurs);
        assertEquals(50, m.livres);
        assertEquals(11, m.requetesSql, "1 requete pour les auteurs + 10 pour les collections");
    }

    @Test
    void joinFetch_uneSeuleRequeteSansDoublons() {
        Mesure m = perf.testPerformanceAvecJoinFetch();
        assertEquals(1, m.requetesSql);
        assertEquals(10, m.auteurs, "DISTINCT : pas de doublons d'auteurs");
        assertEquals(50, m.livres);
    }

    @Test
    void entityGraph_uneSeuleRequete() {
        Mesure m = perf.testPerformanceAvecEntityGraph();
        assertEquals(1, m.requetesSql);
        assertEquals(10, m.auteurs);
        assertEquals(50, m.livres);
    }

    @Test
    void cacheL2_laDeuxiemeLectureNeTouchePasLaBase() {
        Mesure[] m = perf.testPerformanceAvecCache(perf.idsAuteurs());
        assertTrue(m[0].requetesSql > 0, "1re lecture : base de donnees");
        assertEquals(0, m[1].requetesSql, "2e lecture : tout vient du cache L2");
        assertTrue(m[1].cacheL2Hits >= 10 + 10 + 50, "auteurs + collections + livres");
        assertEquals(50, m[1].livres);
    }

    @Test
    void queryCache_evitesLaRequeteJpql() {
        Mesure[] m = perf.testQueryCache();
        assertTrue(m[0].requetesSql >= 1, "sans query cache, la JPQL est re-executee");
        assertTrue(m[1].requetesSql >= 1);
        assertEquals(0, m[2].requetesSql, "2e execution servie par le cache de requetes + cache L2");
        assertEquals(1, m[2].queryCacheHits);
    }

    @Test
    void readWrite_uneModificationEstVisibleApresMiseEnCache() {
        Long id = perf.idsAuteurs().get(0);
        EntityManager em = emf.createEntityManager();
        em.find(Auteur.class, id);                 // mise en cache
        em.close();

        em = emf.createEntityManager();
        em.getTransaction().begin();
        em.find(Auteur.class, id).setNom("Auteur renomme");
        em.getTransaction().commit();               // READ_WRITE : le cache est mis a jour
        em.close();

        em = emf.createEntityManager();
        assertEquals("Auteur renomme", em.find(Auteur.class, id).getNom());
        em.close();
    }
}
