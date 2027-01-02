from pathlib import Path
import re,json
root=Path(__file__).resolve().parents[1]; out=root/'app/src/main/java/io/github/igorcv88/oneuiliquidglass/config'
text=(root/'docs/PROPERTY_CATALOG_2026-10-26.md').read_text()
rows={}
for line in text.splitlines():
 m=re.match(r'\| `([a-z][a-z0-9.]*)` \| (.*?) \| (.*?) \|(?: (.*?) \|)?$',line)
 if not m: continue
 key,default,domain,desc=m.groups()
 if key in rows: continue
 if key=='sf.optics': default='0'; domain='readonly'; desc='Indicador de versão; não comprova reescrita ou execução do shader.'
 # Clear Glass compiled-mode marker: absent means unknown, never "off" or "active".
 if key=='sf.clear': default=''; domain='readonly'; desc='Último programa compilado: modos Clear Glass e clareamentos efetivos (hu:<modo>,kg:<modo>,hl:<lift>,kl:<lift>,o:<optics>,t:<trace>; só hu/kg = biblioteca anterior à rodada 8); ausente = desconhecido, não confirma ativação.'
 rows[key]=(default,domain,desc or domain)
READONLY=('sf.optics','sf.clear')
assert len(rows)==296,len(rows)
# Literal bounds follow Tuning; native limits are deliberately conservative UI limits, not C clamps.
bools=set('lockedshadetone livelens shadeblur sfrefract liveblur kgwinblur kgsharedoptics pillglass textswap headertone icontone popuptone popuplock hupolicy shadelightadapt orphandraw shadelocal panelnativegray perf trace sf.norewrite sf.kgfixedrim qs.tilelight qs.tiledark qs.hideoffdiscs'.split())
ints=set('qs.edgeblur rimhz hz hzkg tint lensmaxage lenssettle lenstransition liveradius liveshaderadius semradius semradiuslens semalpha kgblurpath shadeblurpath hublurpath kgblurradius pillblur kgoptics huoptics livedarkalpha livedarkfill kgdarkalpha kgdarkfill shadescaleveil panelblurcap sf.taps sf.kgtaps edgepremul'.split())
ints.update(('iconmode','statusmaxicons','iconinkmode','statusinkmode'))
ints.update(('energymode','energythreshold','energyhysteresis','energysurfaces'))
bools.update(('energycharging','energysaver'))
enums={'qs.lightstyle':'obsidian,light','backdrop':'auto,hybrid,capture,grid,off','profile':'lens,snell','lensgate':'directional,conservative','semcurve':'auto,spatial,dim,ultra,none','semshape':'auto,single,path,four,none','shadetone':'0,1,2,3','sf.debug':'0,1,2,5'}
native={'core':(0,128),'taps':(1,64),'ramp':(.1,4),'hubloom':(0,2),'edgeblur':(0,48),'hublur':(0,2),'hubodylens':(0,.15),'hurefract':(0,1.2),'kgcore':(0,128),'kgtaps':(1,64),'kgramp':(.1,4),'kgsat':(0,2.5),'kgtone':(0,1),'kgrim':(0,2),'kgspec':(0,1),'kgflat':(0,1),'kglevel':(0,1),'kgcool':(0,1),'kgtilt':(0,3.141593),'kgline':(0,2),'kgcorecap':(0,128),'kgflatcap':(0,1),'kgcoredim':(0,1),'kgglow':(0,2),'kggradient':(0,1),'kgband':(0,1),'kgbodylens':(0,.15),'kgblurexp':(1,4),'kgedgeblur':(0,48),'kgblur':(0,2),'kgrefract':(0,1.2),'shadecap':(.2,1),'shadelift':(0,.8),'hulight':(0,1),'kglight':(0,1),'kgdepth':(1.5,48),'shadelight':(0,1),'qslens':(0,.5),'qsbody':(0,1),'qsdepth':(1.5,48),'qslight':(0,2)}
native['kgfixedrim']=(0,1)
# Edge diffusion (optics 22): refract.h oulg_fix_params domains.
native.update({'hudiffuse':(0,1),'kgdiffuse':(0,1),'shadediffuse':(0,1),'hudiffreach':(1.5,48),'shadediffreach':(1.5,48)})
# Clear Glass: the same domains oulg_fix_clear (sfhook/refract.h) accepts; modes are integers 0-2.
ints.update(('sf.huclear','sf.kgclear','sf.hckernel'))
native.update({'huclear':(0,2),'kgclear':(0,2),'kcveil':(0,.2),'kclevel':(.1,.85),'kcdim':(0,.3),'kcknee':(0,.6),'kcsat':(.9,1.3),'kccool':(0,2)})
for p in ('hc','kc'):
 native.update({p+'band':(.42,1),p+'amp':(0,.5),p+'body':(0,.15),p+'body2':(0,.05),p+'edge':(0,48),p+'core':(0,48),p+'blurexp':(1,4)})
# Clear human titles; descriptions and units remain the audited catalogue's text.
titles={'qs.darkfill':'Véu sobre fundo colorido (descontinuado)','qs.lightfill':'Tom sobre fundo claro','qs.darkcolor':'Cor do véu escuro (descontinuado)','qs.lightcolor':'Cor do tom sobre fundo claro','qs.idle':'Disco desligado (descontinuado)','qs.active':'Círculos ligados (descontinuado)','qs.darkrim':'Contorno sobre fundo colorido','qs.lightrim':'Contorno sobre fundo claro','qs.edgeblur':'Desfoque da borda','qs.outer':'Espessura do slider','qs.track':'Trilho antigo (descontinuado)','qs.fill':'Espessura do preenchimento','qs.lightstyle':'Estilo antigo (descontinuado)','sf.qslight':'Luz pela borda dos controles rápidos','sflens':'Refração da borda','liveradius':'Blur do pop-up','liveshaderadius':'Blur da central','kgblurradius':'Blur do bloqueio','liveglint':'Reflexo do pop-up','shadeglint':'Reflexo da central','kgglint':'Reflexo do bloqueio','liverim':'Contorno do pop-up','kgrim':'Contorno do bloqueio','veilmax':'Véu máximo de contraste','lightglass':'Transparência clara','shadelightglass':'Transparência clara da central','lighttone':'Cor do vidro claro','sfrefract':'Modo do compositor (helper)','liveblur':'Material APK-only','backdrop':'Origem do fundo','profile':'Modelo de refração','sf.optics':'Versão anunciada pelo compositor','shadetone':'Proteção de legibilidade','lensgate':'Proteção contra movimento','textswap':'Cor adaptativa do texto','headertone':'Cor do cabeçalho','icontone':'Cor dos ícones','popuplock':'Estabilizar contraste do pop-up','orphandraw':'Tom no primeiro desenho da central','popuptone':'Contraste do pop-up','paneldim':'Escurecimento do painel','headergap':'Espaço do cabeçalho','pillglass':'Vidro no overflow','pillblur':'Blur do overflow','shadeblur':'Blur por cartão','ior':'Índice de refração','sat':'Saturação','disp':'Dispersão RGB','lens':'Deslocamento da lente','refract':'Refração Snell','blur':'Blur da captura','rimhz':'Frequência da borda','rimblur':'Blur da borda','hz':'Frequência do pop-up','hzkg':'Frequência do bloqueio','tint':'Alpha do véu','lensmaxage':'Idade máxima da captura','lenssettle':'Espera após gesto','lenstransition':'Janela após transição','lensregiondiff':'Limiar de movimento','livelens':'Lente capturada','liveoptics':'Iluminação de borda','livesheen':'Brilho superior','semradius':'Blur Samsung','semradiuslens':'Blur sob a lente','semcurve':'Curva Samsung','semalpha':'Alpha Samsung','semshape':'Região Samsung','kgblurpath':'Caminho de blur do bloqueio','shadeblurpath':'Caminho de blur da central','hublurpath':'Caminho de blur do pop-up','shadefadecut':'Corte de blur no fade','hufadecut':'Lente do pop-up na entrada','kgwinblur':'Blur da janela no bloqueio','kgoptics':'Perfil óptico do bloqueio','huoptics':'Perfil do bloqueio no pop-up','kglens':'Força da lente do bloqueio','shadecap':'Teto de luminância','shadeveilshare':'Alcance do véu comum','shadelift':'Piso de luminância','stylelo':'Limiar inferior de estilo','stylehi':'Limiar superior de estilo','lightoutline':'Contorno do vidro claro','lightedge':'Espessura da borda clara','livedarkalpha':'Alpha claro no pop-up escuro','livedarkfill':'Preenchimento do pop-up escuro','kgdarkalpha':'Alpha claro no bloqueio escuro','kgdarkfill':'Preenchimento do bloqueio escuro','shadescaleveil':'Véu durante escala','shadelocal':'Medir cada cartão','perf':'Métricas de tempo','trace':'Diagnóstico de árvores','edgepremul':'Alpha premultiplicado da borda (experimento)'}
titles['sf.qslight']='Luz pela borda da Central de controle'
titles['sf.clear']='Modos Clear Glass compilados'
titles.update({'sf.huclear':'Clear Glass no pop-up','sf.kgclear':'Clear Glass no bloqueio',
               'sf.kcveil':'Véu do Clear Glass','sf.kclevel':'Nível do véu do Clear Glass',
               'sf.kcdim':'Escurecimento do Clear Glass','sf.kcknee':'Compressão de realces do Clear Glass',
               'sf.kcsat':'Saturação do Clear Glass','sf.kccool':'Matiz fria do Clear Glass'})
# Unlocked-shade refraction (optics 26): oulg_fix_clear's sr* domains; the module's own switch and radius.
bools.update(('shaderefract','shaderefractdiag','shadelightadapt','hupolicy','shadeinkprefer','shaderegionfade','shadestructpanel','shadehdr'))
titles.update({'shadeinkprefer':'Preferir a tinta mais legível','shaderegionfade':'Fade contínuo da região refrativa'})
titles.update({'shadebodyneutralgain':'Brilho do corpo sobre fundo neutro','shadebodychromagain':'Brilho do corpo sobre fundo colorido',
               'shadeedgeneutralgain':'Borda sobre fundo neutro','shadeedgechromagain':'Borda sobre fundo colorido'})
titles.update({'shadesample':'Cadência de detecção da central','shadelightadapt':'Brilho do corpo nas revisões','hupolicy':'Política perceptual do pop-up'})
ints.update(('shadesample','paneldimramp'));
titles.update({'paneldimramp':'Entrada do escurecimento do painel','shadehdr':'Contraste da central com HDR'})
ints.update(('shaderefractradius','shadecardradius','sf.shaderefract','sf.srfilter','sf.srdiag','sf.srstructtaps','sf.srstructdiag'))
# PR 235 R5 (sfhook/struct.h): oulg_fix_struct's domains.
native.update({'srstruct':(0,1),'srstructreach':(16,96),'srstructlo':(.02,.3),'srstructtaps':(4,12),'srstructdiag':(0,1)})
titles.update({'sf.srstruct':'Supressão de estruturas no blur','sf.srstructreach':'Alcance da supressão','sf.srstructlo':'Limiar da supressão',
               'sf.srstructtaps':'Amostras da supressão','sf.srstructdiag':'Diagnóstico da supressão','shadestructpanel':'Supressão também no painel'})
native.update({'shaderefract':(0,1),'shaderefractdiag':(0,1),'srband':(.42,1),'sramp':(0,.5),'srbody':(0,.15),'sredge':(0,64),'srcore':(0,64),'srdim':(0,.3),'srlight':(0,2),'srfilter':(0,1),'srlong':(1,2.5),'srrim':(0,1.5),'srdiag':(0,1)})
titles.update({'shaderefract':'Refração dos cartões','shaderefractdiag':'Diagnóstico da refração','shaderefractradius':'Blur da região refrativa','shadecardradius':'Blur próprio dos cartões',
               'sf.shaderefract':'Material refrativo do compositor','sf.srband':'Largura da banda refrativa',
               'sf.sramp':'Intensidade da refração da borda','sf.srbody':'Refração do corpo da central',
               'sf.sredge':'Blur adicional da borda','sf.srcore':'Blur adicional do miolo',
               'sf.srdim':'Continuidade do corpo com o painel','sf.srlight':'Luz adicional do compositor',
               'sf.srfilter':'Filtragem nativa/disco','sf.srlong':'Intensidade relativa nas bordas longas',
               'sf.srrim':'Luz de borda da cor amostrada','sf.srdiag':'Diagnóstico compilado da refração'})

# Heads-up meniscus and clear material (oulg_fix_clear).
native.update({'hcfold':(0,3),'hcsat':(.9,2),'hcscrim':(0,.6),'hcscrimmax':(0,.8),'hcadapt':(0,1),'kcfold':(0,3),'hclift':(0,2),'kclift':(0,2),'hcneutral':(0,1),'hckernel':(0,3),'hchlneutral':(0,1),'hcdisp':(0,.3),'kcdisp':(0,.3),'srdisp':(0,.3),'srglint':(0,1.5),'srlip':(0,1.5),'srgleam':(0,1.5),'srclear':(0,1),'qsclear':(0,1),'kcpool':(0,1.5),'srpool':(0,1.5),'kctint':(0,2),'kchair':(0,1.5),'kcwrap':(0,1)})
titles.update({'sf.hcfold':'Menisco do Clear Glass (pop-up)','sf.hcsat':'Saturação do Clear Glass (pop-up)','sf.hcscrim':'Escurecimento mínimo do Clear Glass (pop-up)','sf.hcscrimmax':'Escurecimento máximo do Clear Glass (pop-up)','sf.hcadapt':'Blur adaptativo do Clear Glass (pop-up)','sf.kcfold':'Menisco do Clear Glass (bloqueio)','sf.hclift':'Clareamento do Clear Glass (pop-up)','sf.kclift':'Clareamento do Clear Glass (bloqueio)','sf.hcneutral':'Neutralização antiga dos brancos (legado, pop-up)','sf.hchlneutral':'Neutralidade dos realces do Clear Glass (pop-up)','sf.hckernel':'Kernel do blur do Clear Glass (pop-up)','sf.hcdisp':'Dispersão cromática do Clear Glass (pop-up)','sf.kcdisp':'Dispersão cromática do Clear Glass (bloqueio)','sf.srdisp':'Dispersão cromática da borda','sf.srglint':'Reflexo sensível à cor','sf.srlip':'Contorno externo adaptativo','sf.srgleam':'Brilho angular de borda','sf.srclear':'Clear Glass do bloqueio na central','sf.qsclear':'Clear Glass do bloqueio nos controles','sf.kcpool':'Acúmulo de luz na borda oposta (Clear Glass)','sf.srpool':'Acúmulo de luz na borda oposta','sf.kctint':'Borda tingida pela própria cor','sf.kchair':'Contorno escuro lateral fino','sf.kcwrap':'Envolvimento de luz externa na borda'})
for p,s in (('sf.hc','pop-up'),('sf.kc','bloqueio')):
 titles.update({p+'band':f'Banda de refração do Clear Glass ({s})',p+'amp':f'Refração da borda do Clear Glass ({s})',
                p+'body':f'Refração do corpo do Clear Glass ({s})',p+'body2':f'Domo cúbico do Clear Glass ({s})',
                p+'edge':f'Blur do contorno do Clear Glass ({s})',p+'core':f'Blur do miolo do Clear Glass ({s})',
                p+'blurexp':f'Subida do blur do Clear Glass ({s})'})
titles['shadedarkglass']='Opacidade escura da central'
titles.update({'popuplinegain':'Luz da linha externa','kglinegain':'Luz da linha externa','shadelinegain':'Luz da linha externa'})
titles.update({'popuplinebase':'Brilho basal da linha','kglinebase':'Brilho basal da linha','shadelinebase':'Brilho basal da linha'})
titles.update({'shadediffuse':'Difusão da borda','shadediffreach':'Alcance da difusão','sf.hudiffuse':'Difusão da borda','sf.kgdiffuse':'Difusão da borda',
               'sf.shadediffuse':'Difusão da borda (lente)','sf.hudiffreach':'Alcance da difusão','sf.shadediffreach':'Alcance da difusão (lente)'})
titles['qs.hideoffdiscs']='Discos desligados sem fundo'
titles['lockedshadetone']='Tom adaptativo sobre o bloqueio'
titles['shadebodylift']='Brilho do corpo'
titles['cardradius']='Raio dos cantos dos cartões'
titles['cardminheight']='Altura mínima dos cartões'
titles['mediaart']='Opacidade da capa de mídia'
titles['kgsharedoptics']='Óptica da Now Bar (comparação)'
titles.update({'panelblurcap':'Limite de desfoque do fundo','panelnativegray':'Véu cinza da Samsung','panelcolor':'Cor do fundo da central',
               'qs.glint':'Reflexo extra no topo esquerdo','qs.sliderlightcolor':'Preenchimento de slider claro',
               'qs.sliderdarkcolor':'Preenchimento de slider colorido',
               'qs.lightglassopacity':'Opacidade das cápsulas sobre fundo claro',
               'qs.lightglasscolor':'Cor do vidro das cápsulas claras',
               'qs.lightoptics':'Iluminação da lente sobre fundo claro'})
titles.update({'energymode':'Suspender o vidro com bateria baixa','energythreshold':'Limite de bateria','energyhysteresis':'Retomar acima do limite em','energycharging':'Manter o vidro carregando','energysurfaces':'Superfícies afetadas','energysaver':'Seguir a Economia de bateria'})
titles['iconmode']='Ícones de notificações'
titles.update({'iconcardsize':'Tamanho dos ícones das notificações','statusiconsize':'Tamanho dos ícones da barra de status',
               'statusmaxicons':'Máximo de ícones visíveis','iconinkmode':'Cor dos ícones nas notificações',
               'iconfixedink':'Cor fixa nas notificações','iconlightink':'Ícones sobre fundo claro',
               'icondarkink':'Ícones sobre fundo colorido','statusinkmode':'Cor da barra de status',
               'statusfixedink':'Cor fixa da barra de status','statuslightink':'Barra de status sobre fundo claro',
               'statusdarkink':'Barra de status sobre fundo colorido'})
# InstallerX operation dialog (refract.h oulg_fix_ix; diagnostics/installerx/IxLook).
ints.update(('sf.ix','ix.tint','ix.blur','ix.outblur'))
native.update({'ix':(0,1),'ixlens':(0,.6),'ixamp':(0,.5),'ixband':(.1,1),'ixdisp':(0,.3),'ixlift':(0,2),'ixsat':(.5,2),'ixlight':(0,2),'ixlwidth':(2,64),
               'ixbody':(0,0.6),'ixrim':(0,1),'ixline':(0,1),'ixprism':(0,4),'ixspec':(0,1),'ixveil':(0,0.6),'ixundim':(0,0.95),'ixabsorb':(0,0.5)})
titles.update({'ix.dim':'Escurecimento atrás do diálogo','ix.tint':'Película escura da superfície','ix.blur':'Blur do cartão','ix.outblur':'Blur externo',
               'sf.ix':'Lente do compositor','sf.ixlens':'Ampliação da superfície','sf.ixamp':'Corte na borda',
               'sf.ixband':'Largura do chanfro','sf.ixdisp':'Dispersão cromática','sf.ixlift':'Clareamento',
               'sf.ixsat':'Saturação','sf.ixlight':'Luz de borda','sf.ixlwidth':'Alcance da luz de borda',
               'sf.ixbody':'Luz no corpo','sf.ixrim':'Reflexo da borda','sf.ixline':'Contorno luminoso','sf.ixprism':'Prisma do contorno','sf.ixspec':'Brilho especular','sf.ixveil':'Luz que penetra','sf.ixundim':'Compensação do escurecimento','sf.ixabsorb':'Absorção da borda'})
q=lambda x:json.dumps(str(x),ensure_ascii=False)
lines=[]
for key,(default,domain,desc) in rows.items():
 sf=key.startswith('sf.') and key not in READONLY
 typ='READONLY' if key in READONLY else 'BOOLEAN' if key in bools else 'ENUM' if key in enums else 'RGB' if key in ('lighttone','qs.darkcolor','qs.lightcolor','qs.lightglasscolor','qs.tilelighton','qs.tilelightoff','qs.tilelightonink','qs.tilelightoffink','qs.tiledarkon','qs.tiledarkoff','qs.tiledarkonink','qs.tiledarkoffink','panelcolor','qs.sliderlightcolor','qs.sliderdarkcolor','iconfixedink','iconlightink','icondarkink','statusfixedink','statuslightink','statusdarkink') else 'INT' if key in ints else 'FLOAT'
 default=default.replace('`','').split(' ')[0]
 # Live compositor inputs must be accepted by the app's fixed numeric helper protocol.
 # Validate at the catalogue boundary so regenerated Java cannot reintroduce ".90".
 if sf and typ in ('FLOAT','INT') and not re.fullmatch(r'-?[0-9]+(?:\.[0-9]+)?',default):
  raise ValueError(f'{key}: noncanonical compositor default {default!r}')
 lo,hi=0,1
 if typ in ('FLOAT','INT'):
  if sf: lo,hi=native[key[3:]]
  else:
   m=re.search(r'(-?\d+(?:\.\d+)?)[–−](\d+(?:\.\d+)?)',domain)
   if m:lo,hi=map(float,m.groups())
   elif key=='kglens':lo,hi=-1,1.2
   elif key=='statusmaxicons':lo,hi=0,10
   elif key in ('iconinkmode','statusinkmode'):lo,hi=0,2
  if key=='kglens': lo,hi=-1,1.2
  if key=='liveradius': default='80'
  if key=='liveshaderadius': default='60'
 scope='shade' if key.startswith('qs.') else 'headsup' if key in ('popuplock','hupolicy','popuplinegain','popuplinebase') else 'shade' if key in ('orphandraw','lockedshadetone') else 'keyguard' if key.startswith(('kg','pill','sf.kg')) or key=='hzkg' else 'shade' if key.startswith(('shade','sf.shade','sf.qs')) or key in ('headertone','paneldim','paneldimramp','shadehdr','panelblurcap','panelnativegray','panelcolor') else 'headsup' if key.startswith(('hu','sf.hu')) or key in ('liveglint','liverim','livedarkalpha','livedarkfill','sf.core','sf.taps','sf.ramp','sf.edgeblur') else 'all'
 group='Central de controle' if key.startswith('qs.') else 'Compositor' if sf else 'Diagnóstico' if key in ('sf.optics','sf.clear','trace','perf','edgepremul') else 'Captura' if key in 'backdrop profile lens refract rimhz rimblur ior blur sat disp hz hzkg tint livelens lensmaxage lenssettle lenstransition lensgate lensregiondiff'.split() else 'Cor e contraste' if key in 'shadetone shadecap shadelift veilmax shadeveilshare stylelo stylehi lightglass lighttone shadelightglass livedarkalpha livedarkfill kgdarkalpha kgdarkfill textswap headertone icontone popuptone popuplock hupolicy shadelightadapt shadeinkprefer shadesample shadebodyneutralgain shadebodychromagain orphandraw lockedshadetone shadescaleveil shadelocal paneldim paneldimramp shadehdr panelnativegray panelcolor semcurve semalpha'.split() else 'Bordas e luz' if key in 'liveoptics livesheen liveglint shadeglint liverim kgrim kgglint lightedge lightoutline sflens kglens kgoptics huoptics kgsharedoptics popuplinegain kglinegain shadelinegain popuplinebase kglinebase shadelinebase shadediffuse shadediffreach shadeedgeneutralgain shadeedgechromagain'.split() else 'Blur e material'
 if key=='shadedarkglass': group='Cor e contraste'
 if key=='sf.qslight': group='Compositor'
 if key=='iconmode' or key.startswith(('icon','statusicon','statusmax','statusfixed','statuslight','statusdark')): group='Ícones'
 if key.startswith('energy'): group='Energia'; scope='all'
 if key.startswith(('ix.','sf.ix')): group='InstallerX'; scope='all'
 if key=='mediaart': scope='shade'
 if key=='hufadecut': scope='headsup'
 if key.startswith('sf.hc'): scope='headsup'
 if key.startswith('sf.kc'): scope='keyguard'
 if key.startswith('sf.sr') or key in ('sf.shaderefract','shaderefract','shaderefractradius','shadecardradius','shaderefractdiag','shadeveilshare'): scope='shade'
 unit='px' if key.endswith('diffreach') else 'ms' if 'ms' in domain else 'Hz' if 'Hz' in domain else 'px' if 'px' in domain or sf and ('core' in key) else 'dp' if key in ('headergap','cardminheight','cardradius') else 'rad' if key=='sf.kgtilt' else ''
 advanced=sf or group in ('Captura','Diagnóstico') or key in ('semcurve','semshape','kgblurpath','shadeblurpath','hublurpath','kgwinblur','huoptics','kgsharedoptics')
 title=titles.get(key, desc.split(': ',1)[-1].split(';')[0])
 dependency='sfrefract=1' if sf or key in ('qs.edgeblur','sflens','kglens','kgoptics','huoptics','kgsharedoptics','semradiuslens') else 'liveblur=1;sfrefract=0;backdrop=auto' if key in ('livelens','liveradius','liveshaderadius','liveoptics','livesheen','liveglint','shadeglint','liverim','kgrim','kgglint','livedarkalpha','livedarkfill','kgdarkalpha','kgdarkfill') else 'backdrop=capture|hybrid|grid' if key in ('profile','lens','refract','ior','disp','blur','sat','hz','hzkg') else ''
 strategy='MATERIAL' if key in 'liveradius liveshaderadius kgblurradius sflens kglens sat lighttone lightglass shadelightglass liveglint shadeglint kgglint liverim kgrim veilmax livedarkalpha livedarkfill kgdarkalpha kgdarkfill sf.core sf.kgcore sf.kgsat'.split() else 'DIAGRAM'
 if key=='shadedarkglass': strategy='MATERIAL'
 if key=='sf.qslight': dependency='sfrefract=1'; advanced=True
 if key=='sf.qslight': lo,hi=0,2
 lines.append('        add(new SettingSpec('+','.join([q(key),q(group),q(scope),q(title),q(desc), 'SettingSpec.Type.'+typ,q(default),str(lo),str(hi),'1' if typ=='INT' else '.05' if key in ('mediaart','shadebodylift','shadebodyneutralgain','shadebodychromagain','shadeedgeneutralgain','shadeedgechromagain') else '.01',q(unit),q(enums.get(key,'')),q(dependency),'true' if advanced else 'false',q(strategy)])+'));')
(out/'SettingsRegistry.java').write_text('''package io.github.igorcv88.oneuiliquidglass.config;
import java.util.*;
/** Generated from the audited catalogue by tools/generate-settings.py. */
public final class SettingsRegistry {
    private static final Map<String, SettingSpec> SPECS = new LinkedHashMap<>();
    static {
'''+ '\n'.join(lines)+'''
    }
    private static void add(SettingSpec spec) { if (SPECS.put(spec.key, spec) != null) throw new IllegalStateException(spec.key); }
    public static SettingSpec get(String key) { return SPECS.get(key); }
    public static Collection<SettingSpec> all() { return Collections.unmodifiableCollection(SPECS.values()); }
    private SettingsRegistry() {}
}
''')
