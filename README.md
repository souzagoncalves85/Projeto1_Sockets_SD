# Sistema distribuído de leilão

O projeto contém um servidor Java e clientes Java e Python. A comunicação usa sockets TCP; o servidor atende cada cliente em uma thread, e cada cliente recebe atualizações em uma thread separada enquanto o participante usa o menu no terminal.

## Requisitos

- JDK com `javac` e `java`
- Python 3

## Compilar

No diretório do projeto:

```sh
javac -encoding UTF-8 ServidorLeilao.java ClienteLeilao.java
```

O limite de participantes simultâneos é definido pela constante `LIMITE_CLIENTES` no início de [ServidorLeilao.java](./ServidorLeilao.java). Altere o valor e recompile para mudar a capacidade.

## Executar

Inicie o servidor primeiro e mantenha esse terminal aberto:

```sh
java ServidorLeilao [porta]
```

A porta padrão é `5000`. Em outros terminais, execute um ou mais clientes:

```sh
java ClienteLeilao [servidor] [porta] [nome]
python3 cliente_leilao.py [servidor] [porta] [nome]
```

Os parâmetros são opcionais. Os padrões são servidor `127.0.0.1`, porta `5000` e solicitação interativa do nome.

## Menu do participante

Após informar o nome, o cliente mostra opções para:

1. **Cadastrar produto e iniciar leilão** — solicita nome do produto, lance inicial e duração em segundos.
2. **Acompanhar leilões ao vivo** — mostra a lista atual e acompanha novos lances e encerramentos em tempo real. Digite `lance` para enviar uma oferta sem sair da tela, ou `voltar` para retornar ao menu.
3. **Ajuda** — explica as regras e como participar.
0. **Sair** — encerra a conexão.

Os valores podem ser digitados com vírgula ou ponto decimal. O primeiro lance deve alcançar o valor inicial; os lances seguintes devem superar a maior oferta. O servidor anuncia os leilões, atualizações e vencedores a todos os participantes conectados e registra as ações no próprio terminal.

Avisos recebidos enquanto o participante está no menu ficam em espera e são exibidos depois que ele escolhe uma opção, sem interromper o prompt. No acompanhamento ao vivo, as atualizações são exibidas imediatamente até o participante digitar `voltar`.
