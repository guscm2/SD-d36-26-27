#!/bin/bash
# Avaliacao de desempenho: lanca tudo, mede e desliga tudo no fim.
# Correr na raiz do projeto, com Java 25, depois de compilar para out/.
java -jar agent/agent.jar A 20001 8 > /dev/null &
java -jar agent/agent.jar B 20002 8 > /dev/null &
java -jar agent/agent.jar C 20003 8 > /dev/null &
java -cp out relay.Relay 30000 > /dev/null &
java -cp out server.Server 12345 1 2000000000 2000000000 > /dev/null &
sleep 3
java -cp out bench.Benchmark localhost 12345
kill $(jobs -p) 2> /dev/null