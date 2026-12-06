# Now Bar durante o movimento no DZIF

A coleta física de Optics 16 contém 781 frames com tempo de apresentação via
metadados Winscope e 41.343 linhas de logcat. O relógio, HDR/SDR e a recuperação
da cápsula após wake já tinham aprovação física.

| Horário de Fortaleza | Região de blur da Now Bar | Observação |
| --- | --- | --- |
| 17:37:06.250 | 846×224, raio 109,91, alpha 1,00 | Início do afundamento. Os atalhos e a notificação mantêm suas regiões. |
| 17:37:06.266 | 840×222, mesmo raio e alpha | O código proporcional cruza o limite superior. O teste GLES de Optics 16 falha nessa transação. |
| 17:37:06.301 | 832×220, mesmo raio e alpha | No vídeo a textura do wallpaper aparece através da cápsula enquanto os ícones e parte do contorno persistem. |
| 17:37:07.182 | 848×224, mesmo raio e alpha | O corpo óptico reaparece no vídeo. |
| 17:37:11.807 | Fim de gesto no KeyguardTouchAnimator | A recuperação inclui 866×229 com alpha 0,41 para a Now Bar às 17:37:11.824 e alpha 0,64 para a notificação. Em outros frames, os atalhos nativos também têm alpha abaixo de 1. |

Durante a pressão, as submissões preservam o blur de 12 px da Now Bar, a região
circular de 159×159 com blur de 300 px do atalho e a região de 1340×216 com blur
de 12 px da notificação, todas com alpha 1,00. O log Java registra um marcador
para a região da Now Bar. O log de submissão vem de threads de trabalho de
renderização e mostra atualizações de posição com o mesmo raio. O mecanismo de
AOSP também atualiza a posição do RenderNode por frame separadamente da cópia de
atributos do drawable. Os dumps e as linhas de RenderEngine identificam camadas,
sem identificação do programa GLES ou valores de uniforms em cada draw físico.

Optics 17 usa uma faixa absoluta de raio entre as bandas dos outros perfis
para carregar a intensidade da lente. As dimensões determinam exclusivamente se a
região tem formato de cápsula e onde o campo óptico é avaliado. A promoção da
precisão no clip vale para leitura do marcador. A cobertura de Skia continua
com a precisão original. O caminho proporcional ainda é aceito para as versões
anteriores do APK. O contrato novo acompanha o raio fixo durante a animação
observada. Um firmware que redimensione os próprios raios antes do shader
pode deslocar o marcador absoluto.

A reprodução usa as dimensões e a ordem registradas no aparelho, as duas
famílias de shaders e o clip elíptico capturado do DZIF. Compara corpo, extremidades
e trilhos com o perfil 1 de referência. Os controles exercitam o atalho nativo,
a notificação, as geometrias sem marcador e a modulação de alpha. O replay
executa programas GLES reais em Mesa com atributos fornecidos pelo teste. A
escolha de programa, os uniforms e a continuidade física no firmware Samsung
continuam a ser verificados no aparelho.
