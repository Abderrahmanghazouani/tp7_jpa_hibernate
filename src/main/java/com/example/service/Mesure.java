package com.example.service;

/** Resultat d'un scenario : temps + chiffres issus des Statistics Hibernate. */
public class Mesure {
    public final String scenario;
    public final long dureeMs;
    public final long requetesSql;
    public final long cacheL2Hits;
    public final long cacheL2Miss;
    public final long queryCacheHits;
    public final int auteurs;
    public final int livres;

    public Mesure(String scenario, long dureeMs, long requetesSql, long cacheL2Hits, long cacheL2Miss,
                  long queryCacheHits, int auteurs, int livres) {
        this.scenario = scenario;
        this.dureeMs = dureeMs;
        this.requetesSql = requetesSql;
        this.cacheL2Hits = cacheL2Hits;
        this.cacheL2Miss = cacheL2Miss;
        this.queryCacheHits = queryCacheHits;
        this.auteurs = auteurs;
        this.livres = livres;
    }

    @Override
    public String toString() {
        return String.format("%-48s | SQL = %2d | L2 hits = %3d | L2 miss = %3d | query cache hits = %d | %2d auteurs, %2d livres | %4d ms",
                scenario, requetesSql, cacheL2Hits, cacheL2Miss, queryCacheHits, auteurs, livres, dureeMs);
    }
}
