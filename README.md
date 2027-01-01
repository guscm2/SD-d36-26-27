# Orquestração de tarefas

Precisa de Java 25. Todos os comandos são executados na raiz do projeto.

## Compilar

    javac -d out $(find src test -name '*.java')

## Executar

Cada programa num terminal:

    java -cp out server.Server [porto [T LC LI]]      # por omissão: 12345 1 100 1000
    java -jar agent/agent.jar A 20001 2               # tipo, porto, N
    java -cp out relay.Relay 30000                    # opcional, um por máquina com agentes
    java -cp out ui.Main [host [porto]]               # por omissão: localhost 12345

O administrador é `admin`, com palavra-passe `admin`. Exemplo, na interface:

    login admin admin
    relay localhost 30000
    agente A localhost 20001 2

O relay tem de ser registado antes dos agentes da mesma máquina, com o mesmo `host`.
O N indicado em `agente` não pode ser maior do que o N com que o agente foi lançado.

Noutra interface, como cliente:

    registar ana segredo UMinho
    login ana segredo
    submeter A A:0 | ola mundo
    estado

O comando `ajuda` mostra os restantes.

## Testes

Cada classe em `test/` tem um `main`, por exemplo:

    java -cp out server.DagTest

## Avaliação de desempenho

    bash bench.sh

O protocolo está descrito em [protocolo.md](protocolo.md).
