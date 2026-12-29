# Via Inteligente — 1.0-alpha (base consolidada)

Este pacote reúne o protótipo Android anterior em uma base única para continuar o desenvolvimento. **É código-fonte, não é APK e não é uma versão pronta para uso público.**

## O que existe nesta base
- Aplicativo Android nativo em Kotlin.
- Mapa OpenStreetMap exibido com osmdroid (visualização 2D).
- Solicitação de permissão e leitura de localização GPS/rede enquanto a tela está ativa.
- Exibição da posição e velocidade informada pelo provedor de localização.
- Busca online de destino via Nominatim e traçado de rota de carro via serviço de demonstração OSRM.
- Registro local de ocorrências e avisos de proximidade por síntese de voz, quando disponível.
- Estrutura experimental de consulta/envio de relatos a um servidor HTTPS configurado pelo próprio usuário.

## O que ainda NÃO está implementado/validado
- APK compilado, instalação ou teste em aparelho.
- Navegação curva a curva, instruções de conversão e recálculo automático durante a viagem.
- Mapa 3D inclinado/rotação automática e seletor 2D/3D.
- Trânsito em tempo real, base confiável/atualizada de radares ou alertas oficiais.
- Download/gestão de mapas offline e navegação offline garantida.
- Contas individuais, autenticação segura por usuário, moderação, reputação e confirmação comunitária.
- Infraestrutura de produção, observabilidade, política de privacidade e conformidade final com Play Store.

## Como abrir e tentar compilar
1. Instale Android Studio atualizado, JDK 17 e Android SDK Platform 35.
2. Abra esta pasta (a que contém `settings.gradle`) no Android Studio.
3. Aguarde a sincronização Gradle e a instalação das dependências.
4. Use **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

A compilação exige internet para baixar plugins e dependências. Este ambiente de preparação não possui Gradle/Android SDK instalados; portanto, não foi possível compilar ou testar o APK aqui.

## Serviços externos e limitações
- A busca usa o serviço público Nominatim.
- O traçado usa a instância pública de demonstração OSRM.
- Ambos podem impor limites, mudar políticas ou ficar indisponíveis; não são garantidos para produção. Antes de lançar, configure provedores adequados, respeite atribuição e políticas, implemente limites, cache e tratamento de falhas.
- Os tiles do mapa são carregados online; o cache incidental do osmdroid **não equivale a mapas offline completos**.

## Servidor experimental de relatos
O código em `servidor/server.py` é apenas uma base de demonstração. Não exponha diretamente na internet. Para qualquer teste remoto, hospede atrás de HTTPS, use autenticação individual, limites, moderação e proteção de dados. Não compartilhe chaves entre usuários nem armazene segredos no APK.

## Segurança ao dirigir
Configure destinos e envie relatos somente com o veículo parado. Obedeça às leis e à sinalização local; dados de radares/velocidade podem estar incompletos ou desatualizados.

## Compilar usando somente o celular (GitHub Actions)
1. No navegador do celular, entre em https://github.com e crie/acesse sua conta.
2. Crie um repositório novo (por exemplo, `via-inteligente`) e envie o conteúdo desta pasta para a raiz do repositório. É necessário que `.github/workflows/android-apk.yml` também seja enviado.
3. No repositório, abra **Actions** > **Gerar APK Android** > **Run workflow**.
4. Aguarde a execução terminar com sucesso. Abra a execução concluída e baixe o artefato `Via-Inteligente-debug`.
5. Extraia o ZIP do artefato e instale `app-debug.apk`. O Android poderá pedir autorização para instalar apps dessa origem.

Este fluxo gera um APK de depuração para testes, não um APK de publicação na Play Store. A compilação ainda pode revelar erros que precisarão ser corrigidos. Não compartilhe senhas, tokens ou chaves privadas no repositório.


## Navegação aprimorada em desenvolvimento
A branch `feature/interface-moderna` inclui uma tela experimental de navegação com instruções de manobra fornecidas pelo OSRM, síntese de voz do Android, posição/velocidade GPS e tentativa de recálculo ao sair da rota. Depende de internet e de serviços públicos de demonstração. Não oferece trânsito em tempo real, alertas oficiais de radar, limite de velocidade confiável ou navegação offline. Teste somente com o veículo parado antes de qualquer uso em deslocamento.
