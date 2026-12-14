package com.example;

import com.example.service.DataInitService;
import com.example.service.Mesure;
import com.example.service.PerformanceTestService;

import javax.persistence.EntityManagerFactory;
import javax.persistence.Persistence;
import java.util.List;

public class App {

    private static final StringBuilder RESUME = new StringBuilder();

    private static void log(Object ligne) {
        System.out.println(ligne);
        RESUME.append(ligne).append(System.lineSeparator());
    }

    public static void main(String[] args) {
        System.setProperty("net.bytebuddy.experimental", "true");
        EntityManagerFactory emf = Persistence.createEntityManagerFactory("hibernate-cache-pu");

        new DataInitService(emf).initData();
        PerformanceTestService perf = new PerformanceTestService(emf);

        System.out.println("\n--- Test sans cache (N+1) ---");
        Mesure sans = perf.testPerformanceSansCache();
        System.out.println("--- Test avec JOIN FETCH ---");
        Mesure joinFetch = perf.testPerformanceAvecJoinFetch();
        System.out.println("--- Test avec Entity Graph ---");
        Mesure graph = perf.testPerformanceAvecEntityGraph();
        System.out.println("--- Test avec cache de second niveau ---");
        Mesure[] cache = perf.testPerformanceAvecCache(perf.idsAuteurs());
        System.out.println("--- Test du cache de requetes ---");
        Mesure[] query = perf.testQueryCache();

        log("=================================== RESULTATS (Hibernate Statistics) ===================================");
        for (Mesure m : List.of(sans, joinFetch, graph, cache[0], cache[1], query[0], query[1], query[2])) {
            log(m);
        }
        log("--------------------------------------------------------------------------------------------------------");
        log("N+1 : " + sans.requetesSql + " requetes (1 pour les auteurs + " + (sans.requetesSql - 1)
                + " pour les livres)  ->  JOIN FETCH / Entity Graph : " + joinFetch.requetesSql + " requete");
        log("Cache L2 : 2e lecture = " + cache[1].requetesSql + " requete SQL, " + cache[1].cacheL2Hits
                + " objets lus dans le cache (auteurs + collections + livres)");

        emf.close();
        System.out.println();
        System.out.println("################ RESUME DE L'EXECUTION ################");
        System.out.print(RESUME);
    }
}
