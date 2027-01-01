window.__ModuleLoader__.load({
  id: '@local/bt-search',
  factory(require) {
    const React = require('react');
    const h = React.createElement;
    const useState = React.useState;
    const useRef = React.useRef;
    const useEffect = React.useEffect || (() => {});
    const useLayoutEffect = React.useLayoutEffect || useEffect;

    /* SHAFT_ENGINE */
  // Liquid navigation: the buttons remain the only interactive controls. The ink
  // under the loupe is a clipped, aria-hidden copy, never a second set of tabs.
  // Geometry and spring targets follow Pixiv-Shaft's WitLiquidGlassTabBar.
  function mountShaftDock(dock, activate) {
    const noop = { sync() {}, cancel() {}, setFrost() {}, destroy() {} };
    if (!dock || !dock.ownerDocument || !dock.querySelectorAll) return noop;
    const doc = dock.ownerDocument, win = doc.defaultView;
    const tabs = Array.from(dock.querySelectorAll('button'));
    if (!win || !tabs.length || !win.requestAnimationFrame) return noop;
    const labels = tabs.map(btn => btn.querySelector('.shaft-label'));
    if (labels.some(label => !label)) return noop;
    // 普通底栏仍由同一套按钮负责导航和字号自适应，不创建折射滤镜或接管手势。
    const plain = dock.dataset.btGlass === 'off';
    const reduce = plain ? { matches:true } : win.matchMedia('(prefers-reduced-motion: reduce), (forced-colors: active)');
    const clamp = (v, low, high) => Math.max(low, Math.min(v, high));
    const px = n => n.toFixed(3) + 'px';
    const rubber = (v, d) => v / (d + Math.abs(v));
    const symbolPaths = {
      search:'M17 10.4a6.8 6.8 0 1 1-13.6 0 6.8 6.8 0 1 1 13.6 0M15.2 15.4l5.5 5.5',
      history:'M3.4 10a8.7 8.7 0 1 1 1.7 7.5M3 4.7V10h5.2M12 7.2v5l3.5 2',
      favorites:'M12 2.7l2.9 6 6.6.9-4.8 4.7 1.1 6.6-5.8-3.1-5.8 3.1 1.1-6.6-4.8-4.7 6.6-.9Z',
    };
    const make = (parent, className) => {
      const el = doc.createElement('span');
      el.className = className;
      el.setAttribute('aria-hidden','true');
      parent.appendChild(el);
      return el;
    };
    const glass = make(dock, 'shaft-platter');
    const lens = make(dock, 'shaft-lens');
    const ink = make(lens, 'shaft-lens-ink');
    const mirrors = tabs.map((btn, i) => {
      const key = btn.dataset.sgSymbol || btn.dataset.tab || btn.id.replace(/^bt-tab-/, '');
      const path = symbolPaths[key] || symbolPaths[['search','history','favorites'][i]] || symbolPaths.settings;
      const drawing = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="none" stroke="black" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" d="'+path+'"/></svg>';
      const icon = 'url("data:image/svg+xml,' + encodeURIComponent(drawing) + '")';
      const mirror = make(make(ink,'shaft-mirror'),'shaft-label');
      mirror.style.setProperty('--sg-icon', icon);
      labels[i].style.setProperty('--sg-icon', icon);
      return mirror;
    });

    // Only the platter samples the frost. Keep its full and fast filters in sync
    // without rebuilding the wavelength maps or softening the foreground ink.
    let frostRadius = 4.5;
    function setFrost(radiusPx) {
      if (disposed || !Number.isFinite(radiusPx)) return;
      frostRadius = Math.round(clamp(radiusPx,0,9)*100)/100;
      dock.style.setProperty('--bt-frost-radius',frostRadius+'px');
      dock.style.setProperty('--bt-lens-radius',Math.round(frostRadius*400/9)/100+'px');
      glass.querySelectorAll('feGaussianBlur').forEach(node=>node.setAttribute('stdDeviation',frostRadius));
    }

    // Build the wavelength maps once per measured geometry. The live page is
    // sampled by the compositor; dragging never reads or copies page pixels.
    function installOptics(night) {
      if (!win.CSS?.supports('backdrop-filter','url(#sg)') || !win.SVGFEImageElement) return null;
      const svgNode = (tag, attrs) => {
        const el = doc.createElementNS('http://www.w3.org/2000/svg',tag);
        Object.entries(attrs).forEach(([k,v])=>el.setAttribute(k,v));
        return el;
      };
      const smooth = (low,high,x) => {
        const a = clamp((x-low)/(high-low),0,1);
        return a*a*(3-2*a);
      };
      const seed = 'sg-'+Math.random().toString(36).slice(2);
      const maps = [], surfaces = [];
      let single = false;
      // Software compositors can miss several frames when both glass planes
      // sample five wavelengths during a drag. Keep the identical green-channel
      // bend and contrast curve in that case. Restore the full spectrum at rest.
      function singleSample(enabled) {
        if (single===enabled) return;
        single = enabled;
        for (const select of surfaces) select(enabled);
      }
      const remove = () => {
        maps.forEach(svg=>svg.remove());
        glass.style.removeProperty('--sg-refraction');
        lens.style.removeProperty('--sg-optics');
        dock.removeAttribute('data-shaft-optics');
      };
      // Coefficients are evaluated in sRGB. Use the original scene luminance
      // for transmission and lift so a bright surface doesn't turn milky.
      function tone(filter) {
        const add = (tag, attrs) => filter.appendChild(svgNode(tag,attrs));
        add('feColorMatrix',{in:'mix4',type:'saturate',values:night?1.18:1.24,result:'vivid'});
        add('feColorMatrix',{in:'mix4',values:'0.2126 0.7152 0.0722 0 0 '.repeat(3)+'0 0 0 1 0',result:'luma'});
        for (const part of ['transmission','light']) {
          const curve = add('feComponentTransfer',{in:'luma',result:part});
          const values = Array.from({length:33},(_,i)=>{
            const b = i/32;
            const frost = .11-.09*smooth(.12,.82,b);
            const gain = night ? .92-.26*smooth(.18,.84,b) : 1-frost;
            const lift = night ? .058-.046*smooth(.10,.60,b) : frost+.024-.014*smooth(.50,.92,b);
            return (part==='transmission'?gain:lift).toFixed(5);
          }).join(' ');
          for (const c of 'RGB') curve.appendChild(svgNode('feFunc'+c,{type:'table',tableValues:values}));
        }
        add('feComposite',{in:'vivid',in2:'transmission',operator:'arithmetic',k1:1,result:'transmitted'});
        add('feComposite',{in:'transmitted',in2:'light',operator:'arithmetic',k2:1,k3:1,result:'glass'});
      }
      // Keep the curved rim clear. Feather the small amount of scattering
      // under captions into the outer lens so scrolling type cannot double up.
      function protectInk(filter,canvas,ctx) {
        const add = (tag,attrs) => filter.appendChild(svgNode(tag,attrs));
        ctx.clearRect(0,0,width,height);
        const band = ctx.createLinearGradient(0,0,0,height);
        for (const [y,a] of [[0,0],[.06,.08],[.18,.93],[.25,1],[.82,1],[.91,.81],[1,0]]) {
          band.addColorStop(y,'rgba(255,255,255,'+a+')');
        }
        ctx.fillStyle = band;
        ctx.fillRect(0,0,width,height);
        const ends = ctx.createLinearGradient(0,0,width,0);
        const edge = Math.min(.23,height*.44/width);
        ends.addColorStop(0,'transparent');
        ends.addColorStop(edge,'#fff');
        ends.addColorStop(1-edge,'#fff');
        ends.addColorStop(1,'transparent');
        ctx.fillStyle = ends;
        ctx.globalCompositeOperation = 'destination-in';
        ctx.fillRect(0,0,width,height);
        add('feImage',{href:canvas.toDataURL(),x:0,y:0,width:'100%',height:'100%',preserveAspectRatio:'none',result:'readingArea'});
        add('feGaussianBlur',{in:'glass',stdDeviation:frostRadius,edgeMode:'duplicate',result:'soft'});
        // Blur the scene behind the ink without painting a light or dark strip.
        add('feComposite',{in:'soft',in2:'readingArea',operator:'in',result:'quiet'});
        add('feComposite',{in:'quiet',in2:'glass',operator:'over'});
      }
      function makeFilter(w,h,inner) {
        // feImage percentages resolve against this viewport. A zero-sized
        // definitions SVG would leave two hard lines across a moving lens.
        const svg = svgNode('svg',{width:'100%',height:'100%','aria-hidden':'true',focusable:'false'});
        svg.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;pointer-events:none';
        maps.push(svg);
        const id = seed+(inner?'-inner':'-outer');
        const filter = svgNode('filter',{id,x:'0%',y:'0%',width:'100%',height:'100%','color-interpolation-filters':'sRGB'});
        const canvas = doc.createElement('canvas');
        canvas.width = w; canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) return false;
        const spectrum = [[.5,0,0],[.5,.25,0],[0,.5,0],[0,.25,.5],[0,0,.5]];
        const fields = spectrum.map(()=>ctx.createImageData(w,h).data);
        const bevel = clamp(.255*h,4,22), amplitude = inner ? .044*height : bevel*2.38;
        const scale = inner?amplitude*2.85:amplitude*2.22;
        const peak = clamp(.09*h,5.6,6.8), core = clamp(.28*h,17.5,22);
        for (let y=0;y<h;y++) for(let x=0;x<w;x++) {
          const dx = x+.5-w/2, dy = y+.5-h/2;
          const nx = dx-clamp(dx,-(w-h)/2,(w-h)/2);
          const r = Math.hypot(nx,dy) || 1, depth = h/2-r;
          const u = clamp((depth+.5)/(peak+.5),0,1);
          const roll = clamp(1-depth/bevel,0,1);
          const slope = inner ? Math.pow(Math.sin(u*Math.PI/2),.72)*(1-smooth(peak+1.2,core,depth)) :
            Math.sqrt(1-roll*roll)-1;
          const offset = 4*(y*w+x);
          // Keep the lifted droplet inside its sampling patch. Limit the
          // colored fringes to the curved ends and leave the text sharp.
          const bend = inner ? Math.min(amplitude*slope,Math.max(0,(depth-1)*.69)) : amplitude*slope;
          const split = inner ? .36*slope*Math.min(1,nx*nx/(r*r*.22)) : -.095*slope;
          const fringe = Math.abs(bend*split);
          for (let i=0;i<5;i++) {
            let band = (i-2)*.5;
            if (fringe<.25) band = 0;
            else if (fringe<1.35 && !inner) band = Math.sign(band);
            const displacement = 255*bend*(1+band*split)/(scale*r);
            const pixels = fields[i];
            pixels[offset] = 127.5+nx*displacement;
            pixels[offset+1] = 127.5+dy*displacement;
            pixels[offset+3] = 255;
          }
        }
        const map = ctx.createImageData(w,h);
        filter.appendChild(svgNode('feFlood',{'flood-color':'#808080',result:'neutral'}));
        spectrum.forEach(([r,g,b],i)=>{
          map.data.set(fields[i]);
          ctx.putImageData(map,0,0);
          filter.appendChild(svgNode('feImage',{href:canvas.toDataURL(),x:0,y:0,width:'100%',height:'100%',preserveAspectRatio:'none',result:'normalMap'+i}));
          filter.appendChild(svgNode('feComposite',{in:'normalMap'+i,in2:'neutral',operator:'over',result:'bend'+i}));
          filter.appendChild(svgNode('feDisplacementMap',{in:'SourceGraphic',in2:'bend'+i,xChannelSelector:'R',yChannelSelector:'G',scale,result:'band'+i}));
          const values = [r,0,0,0,0,0,g,0,0,0,0,0,b,0,0,0,0,0,1,0];
          filter.appendChild(svgNode('feColorMatrix',{in:'band'+i,values:values.join(' '),result:i?'ink'+i:'mix0'}));
          if (i) filter.appendChild(svgNode('feComposite',{in:'mix'+(i-1),in2:'ink'+i,operator:'arithmetic',k2:1,k3:1,result:'mix'+i}));
        });
        if (!inner) {
          tone(filter);
          protectInk(filter,canvas,ctx);
        }
        svg.appendChild(filter);
        (inner?lens:glass).appendChild(svg);
        const prop = inner?'--sg-optics':'--sg-refraction';
        const effect = inner?'saturate(1.18) ':'';
        const target = inner ? lens : glass;
        const apply = key => target.style.setProperty(prop,effect+'url("#'+key+'")');
        apply(id);
        let quick;
        surfaces.push(enabled=>{
          if (enabled && !quick) {
            quick = filter.cloneNode(false);
            quick.id = id+'-single';
            for (const src of filter.children) {
              const result = src.getAttribute('result') || '';
              if (/^(normalMap|bend|band|mix|ink)\d+$/.test(result) &&
                  !['normalMap2','bend2','band2'].includes(result)) continue;
              const node = src.cloneNode(true);
              if (result==='band2') node.setAttribute('result','mix4');
              quick.appendChild(node);
            }
            svg.appendChild(quick);
          }
          apply(enabled ? quick.id : id);
        });
        return true;
      }
      try {
        if (makeFilter(width,height,false) && makeFilter(Math.round(peakW),Math.round(peakH),true)) {
          dock.setAttribute('data-shaft-optics','');
          return { remove, singleSample };
        }
      } catch (_) { /* A restricted host can still render the standard glass. */ }
      remove();
      return null;
    }
    let optics = null, opticalKey = '';
    function refreshOptics() {
      if (!width || !height || disposed) return;
      const dark = win.getComputedStyle(dock).getPropertyValue('--sg-night').trim()==='1';
      const key = [width,height,dark,reduce.matches].join('/');
      if (key===opticalKey) return;
      opticalKey = key;
      optics?.remove();
      optics = reduce.matches ? null : installOptics(dark);
    }
    // Positions live in unscaled layout coordinates, including while scrubbing.
    const axis = v => ({ value:v, velocity:0, goal:v });
    const scale = axis(1), lift = axis(0), center = axis(0), flow = axis(0);
    const pullX = axis(0), pullY = axis(0), stretch = axis(0), wall = axis(0);
    const axes = [scale,lift,center,flow,pullX,pullY,stretch,wall];
    const snap = a => { a.value = a.goal; a.velocity = 0; };
    const step = (a, k, damping, dt) => {
      const force = k*(a.goal-a.value) - 2*damping*Math.sqrt(k)*a.velocity;
      a.velocity += force*dt;
      a.value += a.velocity*dt;
    };
    const current = () => Math.max(0,tabs.findIndex(t => t.getAttribute('aria-selected') === 'true' ||
      t.getAttribute('aria-current') === 'page' || t.classList.contains('active')));
    let selected = current(), gesture = null, releaseAt = 0, frame = 0, previous = 0;
    let width = 0, height = 0, pitch = 0, restW = 0, restH = 0, peakW = 0, peakH = 0;
    let disposed = false, skipNativeUntil = 0;
    let slowFrames = 0, simplifyUntil = 0;
    const slot = index => 6 + (index+.5)*pitch;
    const nearest = x => clamp(Math.floor((x-6)/pitch), 0, tabs.length-1);
    const resetPull = () => { pullX.goal = pullY.goal = stretch.goal = wall.goal = 0; };
    function hold(on) {
      scale.goal = on ? 1.04 : 1;
      lift.goal = on ? 1 : 0;
      dock.toggleAttribute('data-shaft-pressed',on);
    }
    function reset() {
      releaseAt = 0;
      hold(false);
      resetPull();
      center.goal = slot(selected);
      flow.goal = 0;
      axes.forEach(snap);
      if (frame) win.cancelAnimationFrame(frame);
      frame = previous = slowFrames = 0;
      optics?.singleSample(false);
      paint(false);
    }
    function measure() {
      const w = dock.offsetWidth, h = dock.offsetHeight;
      if (!w || !h || (w===width && h===height)) return;
      width = w; height = h;
      pitch = (width-12)/tabs.length;
      const inset = clamp(height*.075,3.5,5);
      restH = height-2*inset;
      const room = 2*Math.max(slot(0)-inset,restH*.62);
      const ideal = clamp(pitch*1.08,restH*1.62,restH*2.05);
      restW = clamp(ideal,Math.min(restH*1.25,room),Math.max(restH*1.25,room));
      peakH = height*1.135;
      const endWidth = 2*Math.max(slot(0),height/2)+(peakH-height)*1.12;
      peakW = Math.min(Math.max(restW*1.18,peakH*1.5,endWidth),
        Math.max(restW*1.18,Math.min(width*.45,restW*1.34)),Math.max(restW*1.12,endWidth));
      dock.style.setProperty('--sg-full-width',px(width));
      if (gesture) cancel();
      reset();
      refreshOptics();
    }
    function updateLabels() {
      let longest = 0;
      const font = win.getComputedStyle(labels[0]);
      const size = parseFloat(font.fontSize) || 12;
      const ctx = win.CanvasRenderingContext2D && doc.createElement('canvas').getContext('2d');
      if (ctx) ctx.font = font.fontWeight+' '+size+'px '+font.fontFamily;
      labels.forEach((label, i) => {
        const text = label.textContent.trim();
        mirrors[i].dataset.title = text;
        if (ctx) longest = Math.max(longest, ctx.measureText(text).width);
      });
      dock.style.setProperty('--sg-width',px(12+tabs.length*clamp(Math.ceil(longest+14),80,90)));
      dock.style.setProperty('--sg-height',px(Math.max(62,Math.ceil(44+size*1.24))));
      measure();
    }
    // Mask the unmagnified copy just inside the lens. Keep actual button hit
    // targets and focus rings intact, even at intermediate fractional positions.
    function paint(moving) {
      if (!width || !height) return;
      const level = clamp(lift.value,0,1.15), amount = Math.min(1,level);
      const speed = clamp(flow.value,-.24,1.18), pressure = clamp(wall.value,-.2,1.15);
      const sy = (1-.18*speed)*(1+.055*pressure), sx = (1+.165*speed)*(1-.045*pressure);
      const h = (restH+(peakH-restH)*level)*(1+(sy-1)*amount);
      const w = Math.max(1.10*h,(restW+(peakW-restW)*level)*(1+(sx-1)*amount));
      const x = center.value;
      dock.toggleAttribute('data-shaft-moving', moving);
      const style = dock.style;
      style.setProperty('--sg-x',px(pullX.value));
      style.setProperty('--sg-y',px(pullY.value));
      style.setProperty('--sg-scale',scale.value.toFixed(5));
      style.setProperty('--sg-sx',(scale.value+stretch.value).toFixed(5));
      style.setProperty('--sg-lift',amount.toFixed(4));
      lens.style.width = px(w);
      lens.style.height = px(h);
      lens.style.left = px(x);
      ink.style.transformOrigin = px(x)+' 50%';
      ink.style.transform = 'translate('+px(-x)+',-50%) scale('+(1+.14*amount).toFixed(5)+')';
      const radius = h*.5, inset = (height-6-h)*.5;
      for (let i=0;i<labels.length;i++) {
        const dx = x - (6+i*pitch);
        let clip = '';
        if (!reduce.matches && dx+w/2>0 && dx-w/2<pitch) {
          const left = dx-w/2+radius, span = w-h;
          const arc = 'a'+radius+' '+radius+' 0 0 1 0 ';
          clip = 'path(evenodd, "M-1 -1h'+(pitch+2)+'v'+height+'h-'+(pitch+2)+'Z M'+left+' '+inset+'h'+span+arc+h+'h-'+span+arc+(-h)+'Z")';
        }
        labels[i].style.clipPath = clip;
      }
      // Reduced motion still shows one, and only one, copy of the selected ink.
      ink.style.visibility = reduce.matches ? 'hidden' : '';
    }
    function integrate(dt) {
      const count = Math.max(1,Math.ceil(240*dt));
      const active = !!lift.goal, drag = gesture?.drag;
      for (let i=0;i<count;i++) {
        const d = dt/count;
        step(scale,active?310:269,active ? .65 :.61,d);
        step(lift,active?280:310,active ? .72 :.79,d);
        step(center,drag?620:active?340:164,drag ? .86 :active ? .84 :.89,d);
        for (const a of [pullX,pullY,stretch]) step(a,active?420:269,active ? .8 :.61,d);
        flow.goal = lift.value>.08 ? Math.min(1,Math.abs(center.velocity)/640) : 0;
        step(flow,285,.60,d);
        step(wall,340,.74,d);
      }
    }
    function tick(now) {
      frame = 0;
      if (disposed) return;
      if (releaseAt && !gesture && now>=releaseAt) { releaseAt=0; hold(false); }
      const elapsed = previous ? now-previous : 0;
      if (elapsed>0 && elapsed<250 && now>=simplifyUntil) {
        slowFrames = elapsed>29 ? slowFrames+1 : Math.max(0,slowFrames-1);
        if (slowFrames>=3) {
          simplifyUntil = now+15000;
          slowFrames = 0;
        }
      }
      const dt = previous ? clamp(elapsed/1000,0,.05) : 1/120;
      previous = now;
      integrate(dt);
      const settled = !releaseAt && axes.every(a => {
        const tol = a===center || a===pullX || a===pullY ? .04 : .0004;
        return Math.abs(a.value-a.goal)<tol && Math.abs(a.velocity)<tol*10;
      });
      if (settled) {
        flow.goal = 0;
        axes.forEach(snap);
        previous = 0;
      } else frame = win.requestAnimationFrame(tick);
      optics?.singleSample(!settled && now<simplifyUntil);
      paint(!settled || !!lift.goal);
    }
    function animate() {
      if (reduce.matches) return reset();
      if (!frame) tick(win.performance.now());
    }
    function sync() {
      if (disposed) return;
      const index = current();
      if (gesture && index!==selected) cancel();
      if (selected===index) return;
      selected = index;
      center.goal = slot(selected);
      animate();
    }
    function releasePointer() {
      const g = gesture;
      gesture = null;
      if (g && dock.hasPointerCapture?.(g.id)) dock.releasePointerCapture(g.id);
    }
    function cancel() {
      if (disposed) return;
      releasePointer();
      releaseAt = 0;
      selected = current();
      center.goal = slot(selected);
      resetPull();
      hold(false);
      animate();
    }
    function down(e) {
      if (plain || disposed || gesture || e.button!==0 || e.isPrimary===false) return;
      measure();
      if (!width) return;
      const rect = dock.getBoundingClientRect();
      // Undo only the transform applied by this control. A second press during
      // rebound must keep the same coordinate system as the first.
      const left = rect.left+(rect.width-width)*.5-pullX.value;
      const mid = rect.top+rect.height*.5-pullY.value;
      const x = e.clientX-left;
      const index = nearest(x);
      selected = current();
      releaseAt = 0;
      resetPull();
      gesture = { id:e.pointerId, start:win.performance.now(), left, mid,
        x:e.clientX, y:e.clientY, index, drag:false,
        offset:(index===selected?center.value:slot(index))-x };
      skipNativeUntil = 0;
      if (e.cancelable && e.pointerType!=='mouse') e.preventDefault();
      try { dock.setPointerCapture(e.pointerId); } catch (_) { /* synthetic events */ }
      if (!reduce.matches) {
        scale.velocity = Math.max(0,scale.velocity);
        lift.velocity = Math.max(0,lift.velocity);
        center.goal = slot(index);
        hold(true);
        animate();
      }
    }
    function move(e) {
      const g = gesture;
      if (!g || e.pointerId!==g.id) return;
      const dx = e.clientX-g.x, dy = e.clientY-g.y;
      if (!g.drag && Math.abs(dx)>4.4 && Math.abs(dx)>Math.abs(dy)*.55) g.drag = true;
      if (g.drag) {
        const finger = e.clientX-g.left+g.offset*Math.max(0,1-Math.abs(dx)/44);
        const edge = clamp(finger,slot(0),slot(tabs.length-1));
        const pressure = rubber(finger-edge,36);
        center.goal = edge+14*pressure;
        wall.goal = Math.abs(pressure);
        pullX.goal = 2.5*pressure;
        stretch.goal = .008*Math.abs(pressure);
        g.index = nearest(center.goal);
      }
      pullY.goal = 2*rubber(Math.sign(dy)*Math.max(0,Math.abs(dy)-6),48);
      if (!reduce.matches) animate();
    }
    function up(e) {
      const g = gesture;
      if (!g || e.pointerId!==g.id) return;
      skipNativeUntil = win.performance.now()+700;
      if (!g.drag && Math.abs(e.clientY-g.mid)>height*2.4) return cancel();
      if (g.drag) move(e);
      const target = g.drag ? g.index : nearest(e.clientX-g.left);
      const distance = Math.abs(target-selected);
      releasePointer();
      resetPull();
      center.goal = slot(target);
      const until = g.start+Math.min(195,120+(g.drag?0:distance*26));
      const short = lift.value<.65 || (!g.drag && distance && Math.abs(center.value-center.goal)>.24*restW);
      releaseAt = !reduce.matches && short && until>win.performance.now() ? until : 0;
      hold(!!releaseAt);
      selected = target;
      if (!g.drag || distance) {
        if (e.pointerType==='mouse' && doc.activeElement!==tabs[target]) tabs[target].focus({preventScroll:true,focusVisible:false});
        activate(target);
      }
      animate();
    }
    const listeners = [];
    const listen = (el,event,fn,capture=false) => {
      el.addEventListener(event,fn,capture);
      listeners.push(()=>el.removeEventListener(event,fn,capture));
    };
    listen(dock,'pointerdown', down);
    listen(dock,'pointermove', move);
    listen(dock,'pointerup', up);
    const abort = e => {
      if (gesture && e.pointerId===gesture.id) {
        skipNativeUntil = win.performance.now()+700;
        cancel();
      }
    };
    listen(dock,'pointercancel',abort);
    listen(dock,'lostpointercapture',abort);
    listen(dock,'click',e=>{
      if (e.detail>0 && win.performance.now()<skipNativeUntil) {
        e.preventDefault();
        e.stopImmediatePropagation();
      }
    },true);
    listen(dock,'keydown',e=>{ if (e.key==='Escape' && gesture) cancel(); });
    listen(win,'blur',cancel);
    listen(doc,'visibilitychange',()=>{ if(doc.hidden) { cancel(); reset(); } });
    listen(win,'resize',updateLabels);
    if (reduce.addEventListener) listen(reduce,'change',()=>{cancel();reset();refreshOptics();});
    const systemTone = win.matchMedia('(prefers-color-scheme: dark)');
    if (systemTone.addEventListener) listen(systemTone,'change',refreshOptics);
    const tone = win.MutationObserver && new win.MutationObserver(refreshOptics);
    tone?.observe(doc.documentElement,{attributes:true,attributeFilter:['data-theme','class']});
    tone?.observe(dock,{attributes:true,attributeFilter:['data-shaft-dark']});
    const resize = win.ResizeObserver && new win.ResizeObserver(measure);
    resize?.observe(dock);
    const mutation = win.MutationObserver && new win.MutationObserver(updateLabels);
    labels.forEach(label => mutation?.observe(label,{childList:true,subtree:true,characterData:true}));
    dock.setAttribute('data-shaft-ready','');
    updateLabels();
    return { sync, cancel, setFrost, destroy() {
      disposed = true;
      listeners.forEach(dispose=>dispose());
      releasePointer();
      resize?.disconnect();
      mutation?.disconnect();
      tone?.disconnect();
      if (frame) win.cancelAnimationFrame(frame);
      glass.remove(); lens.remove(); optics?.remove();
      dock.style.removeProperty('--bt-frost-radius');
      dock.style.removeProperty('--bt-lens-radius');
      labels.forEach(label=>{label.style.removeProperty('--sg-icon');label.style.clipPath='';});
      for (const key of ['width','height','full-width','scale','sx','x','y','lift']) dock.style.removeProperty('--sg-'+key);
      for (const key of ['ready','pressed','moving']) dock.removeAttribute('data-shaft-'+key);
    } };
  }
  /* END_SHAFT_ENGINE */
    const useMemo = React.useMemo || ((fn) => fn());

    // ------------------------------------------------------------------
    // 模块级常量、配色与持久化键（factory 只执行一次）
    // ------------------------------------------------------------------
    const HOST_API = '/plugins/dsh-plugin-bt-search/search';
    const HEALTH_API = '/plugins/dsh-plugin-bt-search/health';
    // 客户端健康检测请求超时：必须大于服务端 25s 健康聚合总预算，给结果返回 / 网络留余量。
    const HEALTH_REQUEST_TIMEOUT_MS = 30000;
    const ANIMES_API = 'https://api.animes.garden/resources';

    const TYPES = ['动画', '漫画', '音乐', '电影', '剧集', '日剧', 'RAW', '合集', '特摄', '游戏'];
    const SOURCE_META = [
      { id: 'animes', label: '动漫花园', defaultInAll: true, paged: false },
      { id: 'nyaa', label: 'Nyaa', defaultInAll: true, paged: false },
      { id: 'tpb', label: '海盗湾', defaultInAll: true, paged: false },
      { id: 'clm', label: '磁力猫', defaultInAll: true, paged: true },
      { id: 'knaben', label: 'Knaben', defaultInAll: true, paged: false },
      { id: 'acgnx', label: '末日动漫', defaultInAll: true, paged: false },
      { id: 'dmhy', label: '动漫花园直连', defaultInAll: true, paged: false },
      { id: 'eztv', label: 'EZTV', defaultInAll: true, paged: false },
      { id: 'torrents_csv', label: 'TorrentsCSV', defaultInAll: true, paged: false },
      { id: 'yts', label: 'YTS电影', defaultInAll: true, paged: false },
      { id: 'bt4g', label: 'BT4G', defaultInAll: true, paged: false },
      { id: 'solidtorrents', label: 'SolidTorrents', defaultInAll: true, paged: false },
      { id: 'bangumi_moe', label: '萌番组', defaultInAll: true, paged: false },
      { id: 'mikan', label: '蜜柑计划', defaultInAll: true, paged: false },
      { id: 'tokyotosho', label: 'TokyoTosho', defaultInAll: true, paged: false },
      { id: 'limetorrents', label: 'LimeTorrents', defaultInAll: true, paged: false },
      { id: 'torrentdownloads', label: 'TorrentDownloads', defaultInAll: true, paged: false },
      { id: 'bitsearch', label: 'BitSearch', defaultInAll: true, paged: false },
      { id: 'btgoogle', label: 'BTGoogle', defaultInAll: true, paged: false },
      { id: 'animetosho', label: 'AnimeTosho', defaultInAll: true, paged: false },
      { id: 'rutor', label: 'Rutor', defaultInAll: true, paged: false },
    ];
    const SOURCE_IDS = SOURCE_META.map((s) => s.id);
    const DEFAULT_ALL_SOURCES = SOURCE_META.filter((s) => s.defaultInAll).map((s) => s.id);
    const DEFAULT_MIRRORS = 'clm19.vip, clm17.vip, clm9.in';
    const SOURCES = [['all', '全部']].concat(SOURCE_META.map((s) => [s.id, s.label]));

    const SOURCE_LABEL = (() => {
      const m = {};
      for (const s of SOURCE_META) m[s.id] = s.label;
      // moe / ani 是 Anime Garden 透传的原始 provider，额外补齐（不在 SOURCE_META 中）。
      m.moe = '萌番组';
      m.ani = 'ANi';
      return m;
    })();
    const ENABLED_SOURCES_KEY = 'bt-enabled-sources-v4';
    const LEGACY_ENABLED_SOURCES_KEY = 'bt-enabled-sources-v3';
    // 核心 6 源：最早版本「全部」默认聚合的源集合（animes + nyaa + tpb + clm + knaben + acgnx）。
    const CORE_SOURCES = ['animes', 'nyaa', 'tpb', 'clm', 'knaben', 'acgnx'];

    const TYPE_TONE = {
      '动画': '#3b82f6', '漫画': '#8b5cf6', '音乐': '#ec4899', '电影': '#e11d48', '剧集': '#0d9488',
      '日剧': '#0ea5e9', 'RAW': '#64748b', '合集': '#f59e0b', '特摄': '#ef4444', '游戏': '#22c55e', '其他': '#94a3b8',
    };
    const SOURCE_TONE = {
      animes: '#3b82f6', dmhy: '#2563eb', mikan: '#fb923c', moe: '#8b5cf6', ani: '#10b981',
      nyaa: '#06b6d4', tpb: '#a855f7', clm: '#f97316', eztv: '#14b8a6',
      knaben: '#6366f1', acgnx: '#ec4899', torrents_csv: '#0d9488', yts: '#e11d48',
      bt4g: '#0ea5e9', solidtorrents: '#7c3aed', bangumi_moe: '#f43f5e',
      tokyotosho: '#0891b2', limetorrents: '#65a30d', torrentdownloads: '#475569',
      bitsearch: '#eab308', btgoogle: '#4f46e5', animetosho: '#db2777', rutor: '#dc2626',
    };
    const SOURCE_PRIORITY = {
      animes: 6, dmhy: 5, acgnx: 5, bangumi_moe: 5, mikan: 5,
      nyaa: 4, tokyotosho: 4,
      clm: 3, knaben: 3, bt4g: 3, solidtorrents: 3,
      tpb: 2, torrents_csv: 2, yts: 2, limetorrents: 2, torrentdownloads: 2,
      eztv: 1,
      animetosho: 4, bitsearch: 3, btgoogle: 2, rutor: 2,
    };

    const C = {
      base: 'var(--dsw-alias-bg-base, #f6f8fa)',
      layer: 'var(--dsw-alias-bg-layer-1, #ffffff)',
      layer2: 'var(--dsw-alias-bg-layer-2, #f9f9f9)',
      // 浮层 / Toast / 吸底操作条的实底：DSH 的 --dsw-alias-bg-overlay 在暗色主题是中性中灰
      // （bluish-700 ≈ rgb(97,102,107)），并不适合当大块内容底：其上 C.muted / C.okText 小字
      // 只有约 3.5–3.9:1。改用 bg-layer-1（浅色白 / 暗色近黑），随主题 token 自动切换，
      // 不依赖某个固定背景值，保证 muted 与成功/警告/错误 Toast 文字均 ≥ 4.5:1。
      surface: 'var(--dsw-alias-bg-layer-1, #ffffff)',
      border: 'var(--dsw-alias-border-l1, #e3e6ea)',
      borderStrong: 'var(--dsw-alias-border-l2, #cccccc)',
      text: 'var(--dsw-alias-label-primary, #1f2328)',
      muted: 'var(--dsw-alias-label-secondary, #6b7280)',
      brand: 'var(--dsw-alias-brand-primary, #247bbf)',
      // 实心品牌色 / 错误色作为背景时的前景色：浅色主题是白、暗黑主题是深色，自动与 brand 反相。
      onBrand: 'var(--dsw-alias-bg-base, #ffffff)',
      ok: 'var(--dsw-alias-state-success-primary, #16a34a)',
      err: 'var(--dsw-alias-state-error-primary, #b42318)',
      warn: 'var(--dsw-alias-state-warn-primary, #b45309)',
      // 小字语义色（复制成功 / 做种徽标 / 状态与 Toast 文案）：DSH 的 state-*-primary 是
      // 500 色阶（如 green-500、amber-500），直接当小字在浅色底上对比度不足；与主题的
      // label-primary 混合后浅色主题自动压暗、暗色主题自动提亮，保证明暗底都清晰可读。
      okText: 'color-mix(in srgb, var(--dsw-alias-state-success-primary, #16a34a) 55%, var(--dsw-alias-label-primary, #1f2328))',
      warnText: 'color-mix(in srgb, var(--dsw-alias-state-warn-primary, #d97706) 55%, var(--dsw-alias-label-primary, #1f2328))',
      errText: 'color-mix(in srgb, var(--dsw-alias-state-error-primary, #dc2626) 55%, var(--dsw-alias-label-primary, #1f2328))',
      star: '#f5a623',
      // 星标字形（★/☆ 字符本身）：属 WCAG 1.4.11 非文本图形，阈值 3:1。#f5a623 在浅色主题的
      // 卡片/面板底（白）上只有 2.03:1，暗色主题 7.75:1 达标。这里用 color-mix 与 label-primary
      // 混合，随主题自动变深（浅色）/变亮（暗色）：浅色 ≈4.0:1、暗色 ≈9.4:1，两主题均 ≥3:1。
      // 只用于星标字形（4 处 color:）；胶囊边框/底色继续用 C.star 原色
      // ——tint() 只接受 6 位 hex（见 tint()），不能把 C.star 换成 color-mix，否则胶囊边框/底色会退化为 transparent。
      starGlyph: 'color-mix(in srgb, #f5a623 70%, var(--dsw-alias-label-primary, #1f2328))',
    };

    const CLM_PAGE_SIZE = 12;
    const CLM_MAX_PAGE = 80;
    const CLM_MAX_TOTAL = CLM_PAGE_SIZE * CLM_MAX_PAGE;
    const CLM_ALL_LIMIT = 120;
    // 磁力猫站点排序：时间 → time、大小 → length；名称 / 做种数没有服务端排序，使用
    // time 窗口取前 N 条后再在本地排序（与 Host 的 CLM_SORT_MAP 一致）。
    function clmSiteSortOf(sortKey) {
      return sortKey === 'size' ? 'length' : 'time';
    }
    const PAGE_SIZES = [10, 20, 50, 100];
    const DEFAULT_PAGE_SIZE = 20;
    // 流式阅读保护：用户向下滚动超过该像素后，新到的来源结果不再立即重排当前页。
    const STREAM_FREEZE_SCROLL_TOP = 80;
    const TAB_KEYS = ['search', 'history', 'favorites'];
    const LIVE_REGION_ID = 'bt-p-live';
    // Host 普通源 10s、慢源 15s，面板均预留 3s 通信时间。整轮仍以 22s 为限。
    const SOURCE_TIMEOUT_MS = 13000;
    const SLOW_SOURCE_TIMEOUT_MS = 18000;
    const SLOW_SOURCES = new Set([
      'animes', 'solidtorrents', 'mikan', 'tokyotosho', 'bitsearch', 'btgoogle', 'animetosho', 'rutor',
    ]);
    const CLM_TIMEOUT_MS = 13000;
    const ROUND_DEADLINE_MS = 22000;
    const CLIENT_CONCURRENCY = 10;
    // 连续回车 / 改词重搜的输入防抖：只让最后一次提交在窗口结束后生效。
    const SEARCH_SUBMIT_DEBOUNCE_MS = 250;
    const MAX_PEER_COUNT = 10_000_000;
    // 做种/下载数（peer counts）防御性清洗：只接受有限数值且 0..10,000,000；
    // 超过上限（如源返回 4294967327，~2^32）、负值、NaN、Infinity → null（未知）。
    // 0 保留（明确死种）。Host 已清洗，这里再次校验以防御自定义源 / 旧缓存。
    function cleanPeerCount(v) {
      return typeof v === 'number' && Number.isFinite(v) && v >= 0 && v <= MAX_PEER_COUNT ? v : null;
    }
    function cleanPeerFields(r) {
      if (!r || typeof r !== 'object') return r;
      return Object.assign({}, r, {
        seeders: cleanPeerCount(r.seeders),
        leechers: cleanPeerCount(r.leechers),
      });
    }
    const SORT_OPTIONS = [
      ['seeders', '做种数'],
      ['date', '时间'],
      ['size', '大小'],
      ['name', '名称'],
    ];
    // 收藏排序：recent 与 Android 收藏夹默认一致（保持收藏存储顺序，最近收藏在前）。
    const FAV_SORT_OPTIONS = [
      ['recent', '最近收藏'],
      ['title', '标题 A→Z'],
      ['size', '大小 ↓'],
      ['seeders', '做种数 ↓'],
    ];
    const QUICK_FILTERS = [
      { id: '1080p', label: '1080p', test: (r) => /1080[pi]/i.test(r.title || '') },
      { id: '4k', label: '4K', test: (r) => /2160[pi]|\b4k\b|uhd/i.test(r.title || '') },
      { id: 'hevc', label: 'HEVC', test: (r) => /hevc|x265|h\.?265/i.test(r.title || '') },
      { id: 'batch', label: '合集', test: (r) => r.type === '合集' || /合集|全集|batch|complete|s\d{2}\b/i.test(r.title || '') },
      { id: 'seeded', label: '有种', test: (r) => typeof r.seeders === 'number' && r.seeders > 0 && r.seeders <= MAX_PEER_COUNT },
      { id: 'hideDead', label: '隐藏死种', test: (r) => cleanPeerCount(r.seeders) !== 0 },
      { id: 'seed5', label: '≥5种', test: (r) => typeof r.seeders === 'number' && r.seeders >= 5 && r.seeders <= MAX_PEER_COUNT },
      { id: 'seed20', label: '≥20种', test: (r) => typeof r.seeders === 'number' && r.seeders >= 20 && r.seeders <= MAX_PEER_COUNT },
      { id: 'ungrabbed', label: '未取用', needsGrabbed: true },
    ];
    const SIZE_RANGES = [
      ['all', '全部'],
      ['lt1g', '<1GB'],
      ['1to5g', '1–5GB'],
      ['5to20g', '5–20GB'],
      ['gt20g', '>20GB'],
    ];
    const TIME_RANGES = [
      ['all', '全部'],
      ['1d', '24小时'],
      ['7d', '7天内'],
      ['30d', '30天内'],
      ['365d', '1年内'],
    ];
    const FILE_TYPE_OPTIONS = [
      ['all', '全部类型'],
      ['video', '视频'],
      ['image', '图片'],
      ['audio', '音频'],
      ['archive', '压缩包'],
      ['doc', '文档'],
      ['app', '软件/游戏'],
    ];
    const PUBLIC_TRACKERS = [
      'udp://tracker.opentrackr.org:1337/announce',
      'udp://open.stealth.si:80/announce',
      'udp://tracker.torrent.eu.org:451/announce',
      'udp://exodus.desync.com:6969/announce',
      'udp://tracker.dler.org:6969/announce',
      'https://tracker.moeblog.cn:443/announce',
    ];
    const MAX_FAVORITES = 500;
    const MAX_HISTORY = 30;
    // 收藏 Tab 窗口化渲染：每次只构建一批卡片（最多 500 条收藏），点「显示更多」再追加一批。
    const FAV_PAGE_SIZE = 60;
    const FAVORITES_KEY = 'bt-search-favorites';
    const FAVORITE_TAGS_KEY = 'bt-favorite-tags-v1';
    const MAX_FAVORITE_TAGS = 30;
    const GRABBED_KEY = 'bt-grabbed-v1';
    const MAX_GRABBED = 1000;

    // ------------------------------------------------------------------
    // 工具函数（全部纯函数，无 innerHTML，防 XSS）
    // ------------------------------------------------------------------
    function sourceTone(name) { return SOURCE_TONE[name] || '#94a3b8'; }
    function typeTone(name) { return TYPE_TONE[name] || TYPE_TONE['其他']; }
    // 小字文字色：与主题 label-primary 按 50% 混合（浅色自动压暗、暗色自动提亮），
    // 圆点 / 左侧色条 / 背景 tint 仍保留 500 色阶原色。50% 经实测可让全部 TYPE_TONE /
    // SOURCE_TONE 候选色在明暗主题的卡片底、面板底与 14% tint 上均达到 ≥ 4.5:1。
    function toneText(hex) {
      return 'color-mix(in srgb, ' + hex + ' 50%, var(--dsw-alias-label-primary, #1f2328))';
    }
    function tint(hex, alpha) {
      const s = String(hex || '').replace('#', '');
      if (s.length !== 6) return 'transparent';
      const r = parseInt(s.slice(0, 2), 16);
      const g = parseInt(s.slice(2, 4), 16);
      const b = parseInt(s.slice(4, 6), 16);
      return 'rgba(' + r + ',' + g + ',' + b + ',' + alpha + ')';
    }
    // 写前捕获、写后恢复焦点的最小单元：已卸载（isConnected=false）、禁用（disabled=true）
    // 或没有 focus() 的目标一律跳过，交给下一个候选；全部候选都不可用时返回 false（由调用方
    // 继续兜底），绝不把焦点留在 body。
    function focusElementIfUsable(el) {
      if (!el || typeof el.focus !== 'function' || el.disabled) return false;
      if (el.isConnected === false) return false;
      try { el.focus({ preventScroll: true }); } catch (e) { try { el.focus(); } catch (e2) { return false; } }
      return true;
    }

    function loadJson(key, fallback) {
      try {
        const raw = localStorage.getItem(key);
        if (!raw) return fallback;
        return JSON.parse(raw);
      } catch (e) { return fallback; }
    }
    function saveJson(key, val) {
      try { localStorage.setItem(key, JSON.stringify(val)); return true; } catch (e) { return false; }
    }
    // 按持久化的原词区分历史项，不对比大小写折叠或去空白后的近似词。
    const HISTORY_KEY = 'bt-search-history';
    function readHistory() {
      let raw;
      try { raw = localStorage.getItem(HISTORY_KEY); }
      catch { return { items: [], issue: '读取搜索历史失败，请恢复本地存储后重试' }; }
      try {
        const items = raw == null ? [] : JSON.parse(raw);
        if (Array.isArray(items) && items.length <= MAX_HISTORY &&
            items.every(word => typeof word === 'string' && word.trim()) && new Set(items).size === items.length) {
          return { items, raw };
        }
      } catch { /* 保留损坏的原件 */ }
      return { items: [], issue: '搜索历史数据异常，已暂停写入并保留原件' };
    }

    function updateHistory(action) {
      const current = readHistory();
      if (current.issue) return current;
      const { items, raw } = current;
      const { kind, word } = action;
      if (kind === 'clear' && raw !== action.snapshot.raw) {
        return { ...current, warning: '搜索历史已变化，未清空，请核对后重试' };
      }
      if (kind === 'remove' && !items.includes(word)) {
        return { ...current, warning: '这条历史已不存在，已刷新列表' };
      }
      const others = items.filter(item => item !== word);
      const updated = kind === 'clear' ? [] : kind === 'remove' ? others : [word, ...others].slice(0, MAX_HISTORY);
      const value = JSON.stringify(updated);
      if (value === raw) return current;
      // 不支持 Web Locks 的旧宿主也必须在写前检查版本，并以写后读回为准。
      const before = readHistory();
      if (before.issue) return before;
      if (before.raw !== raw) return { ...before, warning: '搜索历史已变化，未写入，请核对后重试' };
      try { localStorage.setItem(HISTORY_KEY, value); }
      catch { return { ...readHistory(), warning: '保存搜索历史失败，请检查本地存储后重试' }; }
      const after = readHistory();
      if (after.issue || after.raw === value) return after;
      return { ...after, warning: '搜索历史保存未确认，请核对最新记录后重试' };
    }

    // 常用筛选仅保存本机筛选项。主搜索、来源、内容分类和排序仍由当前搜索决定。
    const SAVED_FILTER_KEY = 'bt-saved-filters-v1';
    const SAVED_FILTER_LIMIT = 8;
    const SAVED_FILTER_TEXT_LIMIT = 256;
    function savedFilterValue(value) {
      if (!value || typeof value.filterText !== 'string' || !Array.isArray(value.quickFilters) ||
          value.quickFilters.length > QUICK_FILTERS.length ||
          !SIZE_RANGES.some(([v]) => v === value.sizeRange) ||
          !TIME_RANGES.some(([v]) => v === value.timeRange) ||
          !FILE_TYPE_OPTIONS.some(([v]) => v === value.fileType)) return null;
      const filterText = value.filterText.trim();
      const quickFilters = QUICK_FILTERS.filter(q => value.quickFilters.includes(q.id)).map(q => q.id);
      if (filterText.length > SAVED_FILTER_TEXT_LIMIT || /[\r\n]/.test(filterText) ||
          quickFilters.length !== value.quickFilters.length) return null;
      const { sizeRange, timeRange, fileType } = value;
      if (!filterText && !quickFilters.length && [sizeRange, timeRange, fileType].every(v => v === 'all')) return null;
      return { filterText, quickFilters, sizeRange, timeRange, fileType };
    }
    function savedFilterKey(item) {
      return JSON.stringify([item.filterText.toLowerCase(), item.quickFilters, item.sizeRange, item.timeRange, item.fileType]);
    }
    function savedFilterLabel(item) {
      const parts = item.filterText ? ['「' + item.filterText + '」'] : [];
      for (const q of QUICK_FILTERS) if (item.quickFilters.includes(q.id)) parts.push(q.label);
      for (const [v, values] of [[item.fileType,FILE_TYPE_OPTIONS], [item.sizeRange,SIZE_RANGES], [item.timeRange,TIME_RANGES]]) {
        if (v !== 'all') parts.push(values.find(option => option[0] === v)[1]);
      }
      return parts.join(' · ');
    }
    // 遇到损坏或未来版本的记录时不要覆盖原始存储，也不要把无效记录当成可用的空条件。
    function readSavedFilters() {
      const invalid = { items: [], error: '常用筛选数据异常，已保留原记录。' };
      let raw;
      try { raw = localStorage.getItem(SAVED_FILTER_KEY); }
      catch (e) { return { items: [], error: '无法读取本机常用筛选，请检查存储权限。' }; }
      if (raw == null) return { items: [], raw: null };
      if (raw.length > 32768) return invalid;
      let values;
      try { values = JSON.parse(raw); } catch (e) { return invalid; }
      if (!Array.isArray(values) || values.length > SAVED_FILTER_LIMIT) return invalid;
      const items = [];
      for (const v of values) {
        const item = savedFilterValue(v);
        if (!item || typeof v.id !== 'string' || !/^[a-zA-Z0-9-]{1,64}$/.test(v.id) ||
            Object.keys(v).length !== 6 ||
            items.some(i => i.id === v.id || savedFilterKey(i) === savedFilterKey(item))) return invalid;
        items.push({ id: v.id, ...item });
      }
      return { items };
    }

    // 只校验卡片读取所需的结构。旧版仅有标题和磁力或哈希的收藏也可以正常读取。
    const FAVORITE_VALUE_FIELDS = ['id', 'source', 'provider', 'type', 'publisher', 'format',
      'fileCount', 'size', 'seeders', 'leechers', 'createdAt', 'magnet', 'torrent', 'href', 'infoHash'];
    function isFavoriteRecord(row) {
      return row && typeof row === 'object' && !Array.isArray(row)
        && typeof row.title === 'string' && row.title.trim().length > 0
        && FAVORITE_VALUE_FIELDS.every(k => row[k] == null || typeof row[k] !== 'object')
        && ['sources', 'providers'].every(k => row[k] == null
          || (Array.isArray(row[k]) && row[k].every(v => typeof v === 'string')));
    }

    const FAVORITE_FILE_LIMIT = 16 * 1024 * 1024;
    // 同时适用于普通 Blob 和只提供文本的宿主。按 UTF-8 字节计，孤立代理项与编码器一样计 3 字节。
    function favoriteFileTooLarge(text) {
      if (text.length > FAVORITE_FILE_LIMIT) return true;
      if (text.length * 3 <= FAVORITE_FILE_LIMIT) return false;
      let bytes = 0;
      for (let i = 0; i < text.length; i++) {
        const cp = text.codePointAt(i);
        bytes += cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
        if (cp >= 0x10000) i++;
        if (bytes > FAVORITE_FILE_LIMIT) return true;
      }
      return false;
    }

    function parseFavoriteBackup(text) {
      if (favoriteFileTooLarge(text)) return { error: '文件超过 16 MiB' };
      let doc;
      try { doc = JSON.parse(text.replace(/^\uFEFF/, '')); }
      catch { return { error: 'JSON 解析错误' }; }
      if (!Array.isArray(doc) && doc && Object.prototype.hasOwnProperty.call(doc, 'version') && doc.version !== 1) {
        return { error: '不支持此备份版本' };
      }
      const rows = Array.isArray(doc) ? doc : doc?.favorites;
      if (!Array.isArray(rows)) return { error: 'JSON 格式不支持' };
      if (!rows.length) return { error: '文件中没有收藏条目' };
      return { rows };
    }

    // 旧版允许纯标题收藏。带有不可信链接的行不能通过去掉链接退化为纯标题。
    function migrateFavoriteRow(row) {
      if (!isFavoriteRecord(row) || (row.id != null && typeof row.id !== 'string' && !Number.isFinite(row.id))) return null;
      for (const key of ['source', 'infoHash', 'hash', 'info_hash', 'infohash', 'href', 'torrent', 'magnet']) {
        if (row[key] != null && typeof row[key] !== 'string') return null;
      }
      const href = safeHttp(row.href), torrent = safeHttp(row.torrent);
      if ((row.href?.trim() && !href) || (row.torrent?.trim() && !torrent)) return null;
      const magnet = safeMagnet(row.magnet);
      if (row.magnet?.trim() && !magnet) return null;
      const identity = resourceIdentity(row);
      if (magnet && !identity.conflict && !identity.magnet && !identity.hash) return null;
      return { ...row, ...legacyFavoriteFields(row), href, torrent, magnet };
    }

    function loadFavoritesState(previous) {
      let raw;
      try {
        raw = localStorage.getItem(FAVORITES_KEY);
      } catch (e) {
        return { items: [], issue: 'unreadable' };
      }
      // 缺少存储键或合法 [] 才是空库。空字符串也可能是被截断的原件。
      if (previous && !previous.issue && (raw ?? undefined) === previous.raw) return previous;
      if (raw == null) return { items: [] };
      let parsed;
      try {
        parsed = JSON.parse(raw);
      } catch (e) {
        return { items: [], issue: 'invalid', raw };
      }
      if (!Array.isArray(parsed)) return { items: [], issue: 'invalid', raw };
      const items = parsed.filter(isFavoriteRecord);
      const skipped = parsed.length - items.length;
      return skipped ? { items, issue: 'records', skipped, raw } : { items, raw };
    }
    function loadStr(key, fallback) {
      try { const v = localStorage.getItem(key); return v == null ? fallback : v; } catch (e) { return fallback; }
    }
    function saveStr(key, val) {
      try { localStorage.setItem(key, String(val)); return true; } catch (e) { return false; }
    }
    const GLASS_ON = 'bt-glass-enabled';
    const PANEL_GRADIENT = 'bt-panel-gradient';
    const ACCENT_KEY = 'bt-accent-color-v1';
    const CUSTOM_ACCENT_KEY = 'bt-custom-accent-color';
    const SAVED_ACCENTS_KEY = 'bt-saved-accent-colors';
    const SAVED_ACCENT_LIMIT = 24;
    const SAMPLE_ACCENT = '#7C3AED';
    const ACCENTS = [
      ['default', '默认', C.brand, C.brand],
      ['blue', '海蓝', '#1d4ed8', '#93c5fd'],
      ['teal', '青碧', '#0f766e', '#5eead4'],
      ['green', '森绿', '#15803d', '#86efac'],
      ['orange', '暖橙', '#c2410c', '#fdba74'],
      ['rose', '玫红', '#be123c', '#fda4af'],
    ];
    const HOST_COLORS = C;
    const CUSTOM_COLORS = { ...C, brand: 'var(--bt-accent)', onBrand: 'var(--bt-on-accent)' };
    const PICKED_COLORS = { ...CUSTOM_COLORS, brand: 'var(--bt-look-ink)' };
    const accentTint = alpha => 'color-mix(in srgb, var(--bt-accent) ' + Math.round(alpha * 100) + '%, transparent)';
    function normalizeAccent(value) {
      const match = typeof value === 'string' && /^#?([\da-f]{6})$/i.exec(value.trim());
      return match ? '#' + match[1].toUpperCase() : '';
    }
    function readSavedAccents() {
      try {
        const raw = localStorage.getItem(SAVED_ACCENTS_KEY);
        const colors = raw == null ? [] : JSON.parse(raw);
        if (!Array.isArray(colors) || colors.some(value => !normalizeAccent(value))) return null;
        return [...new Set(colors.map(normalizeAccent))];
      } catch { return null; }
    }
    const accentRgb = hex => [1,3,5].map(at => parseInt(hex.slice(at,at+2),16));
    const rgbAccent = rgb => '#' + rgb.map(n => Math.round(n).toString(16).padStart(2,'0')).join('').toUpperCase();
    function accentHsv(hex) {
      const [r,g,b] = accentRgb(hex);
      const top = Math.max(r,g,b), span = top - Math.min(r,g,b);
      const sector = !span ? 0 : top === r ? (g-b)/span : top === g ? 2+(b-r)/span : 4+(r-g)/span;
      return [Math.round((sector*60+360)%360), top ? Math.round(span*100/top) : 0, Math.round(top*100/255)];
    }
    function hsvAccent([h,s,v]) {
      const value = v*255/100;
      return rgbAccent([5,3,1].map(n => {
        const k = (n+h/60)%6;
        return value * (1-s/100*Math.max(0,Math.min(k,4-k,1)));
      }));
    }
    function accentLuminance(rgb) {
      const [r,g,b] = rgb.map(c => c/255 <= .04045 ? c/3294.6 : ((c/255+.055)/1.055)**2.4);
      return .2126*r + .7152*g + .0722*b;
    }
    // 原色用于实心按钮和光晕。文字和焦点线单独调至浅底/深底可辨，不将适配色写回用户色值。
    function pickedAccentStyle(hex) {
      const rgb = accentRgb(hex);
      const ink = dark => {
        for (let step=0; step<=20; step++) {
          const mix = rgb.map(c => Math.round(c + ((dark ? 255 : 0)-c)*step/20));
          const luminance = accentLuminance(mix);
          if (dark ? luminance>=.48 : luminance<=.105) return rgbAccent(mix);
        }
      };
      return {
        '--bt-picked':hex, '--bt-picked-on':accentLuminance(rgb)>.179 ? '#000000' : '#FFFFFF',
        '--bt-picked-light':ink(false), '--bt-picked-dark':ink(true),
      };
    }
    const FROST_PRESETS = [[20, '轻透'], [50, '标准'], [80, '柔雾']];
    const FROST_ON = 'bt-glass-frost-enabled';
    const FROST_LEVEL = 'bt-glass-frost-strength';
    const frostRadius = percent => percent * 9 / 100;
    function loadFrostStrength() {
      const raw = loadStr(FROST_LEVEL, '50');
      return /^(?:[1-9]\d?|100)$/.test(raw) ? Number(raw) : 50;
    }
    function isImeComposing(e) {
      return !!(e && (e.isComposing || (e.nativeEvent && e.nativeEvent.isComposing) || e.keyCode === 229));
    }
    function prefersReducedMotion() {
      try {
        return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
          && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      } catch (e) { return false; }
    }
    // 阶段 92：浏览器 fetch 失败时抛出的 TypeError 是英文（Chrome: Failed to fetch、
    // Firefox: NetworkError when attempting to fetch resource.、Safari: Load failed）。
    // 单源错误徽标、来源状态摘要与「健康检测失败」toast 展示前统一归类为中文；
    // 搜索和测速共用诊断规则，只保留可信提示与页码。
    function friendlyClientErrorMessage(msg) {
      if (msg == null) return '';
      try {
        const s = typeof msg === 'object' ? String(msg.message || '').trim() : String(msg).trim();
        return s || typeof msg === 'object' ? publicSourceText(s, msg) : '';
      } catch { return '请求失败，请稍后重试'; }
    }
    // 只提取固定诊断。限制 cause / AggregateError 的遍历规模，防循环与异常 getter。
    function networkDiagnostic(error) {
      const queue = [error];
      const seen = new Set();
      let secure = false;
      for (let i = 0; i < queue.length; i++) {
        const value = queue[i];
        if (!value || seen.has(value)) continue;
        seen.add(value);
        try {
          const text = typeof value === 'string' ? value : [value.code, value.name, value.message]
            .filter(v => typeof v === 'string').map(v => v.slice(0, 2048)).join(' ');
          if (/\b(?:ABORT_ERR|AbortError)\b/i.test(text)) continue;
          if (/ETIMEDOUT|UND_ERR_(?:CONNECT|HEADERS|BODY)_TIMEOUT|ERR_(?:CONNECTION_)?TIMED_OUT|timed?[\s_-]*out|TimeoutError/i.test(text)) return '请求超时';
          if (/certificate|ERR_(?:TLS_)?CERT_|CERT_HAS_EXPIRED|CERT_NOT_YET_VALID|SELF_SIGNED_CERT|UNABLE_TO_(?:VERIFY_LEAF_SIGNATURE|GET_ISSUER_CERT)/i.test(text)) return '证书校验失败，请稍后重试';
          if (/\b(?:SSL|TLS)\b|(?:SSL|TLS)[_v\d]|handshake/i.test(text)) secure = true;
          if (typeof value !== 'object') continue;
          const cause = value.cause;
          if (cause && queue.length < 12) queue.push(cause);
          const errors = value.errors;
          if (Array.isArray(errors)) {
            for (let j = 0; j < errors.length && queue.length < 12; j++) queue.push(errors[j]);
          }
        } catch { /* 无法读取的异常对象不参与诊断。 */ }
      }
      return secure ? '安全连接失败，请稍后重试' : '';
    }
    // 即使旧版 Host 或直连请求带回原始异常，也只展示可识别的诊断。
    function publicSourceText(s, error) {
      const page = /^第 \d{1,6} 页获取失败：/.exec(s);
      const prefix = page ? page[0] : '';
      const reason = s.slice(prefix.length);
      if ([
        '上游限流', '请求超时', '已取消', '请求已取消', '请求超时，请稍后重试', '请求超时（整体搜索超时）',
        '整体搜索超时，已返回已到达的部分结果', '网络请求失败，请稍后重试',
        '安全连接失败（证书校验未通过或系统时间异常）', '网络连接失败（请检查网络连接或稍后重试）',
        '证书校验失败，请稍后重试', '安全连接失败，请稍后重试',
        '服务限流（HTTP 429），请稍后重试', '服务暂不可用（HTTP 503），请稍后重试',
        '服务暂不可用（HTTP 504），请稍后重试', '服务暂时不可用，请稍后重试', '服务繁忙，请稍后重试',
        '镜像返回非磁力猫页面', '来源访问受限，请稍后重试', '来源验证失败，请稍后重试',
        '解析 JSON 失败', '响应格式异常', '返回格式异常', '没有可用的搜索词',
        '健康检测响应格式异常', '健康检测响应格式异常（返回的不是有效 JSON）',
        'Host 代理未就绪，动漫花园已自动切换直连。'
      ].includes(reason) || /^(?:第 \d{1,6} 页(?:请求超时|抓取失败（已返回部分结果）)|健康检查超时（\d{1,5}(?:\.\d{1,3})? 秒总预算用尽）|健康检测请求失败（HTTP [1-5]\d{2}）)$/.test(reason)) return s;
      const detail = networkDiagnostic(error || reason);
      if (detail) return prefix + detail;
      if (/fetch failed|Failed to fetch|NetworkError|Load failed|network error|net::ERR_|ERR_CONNECTION|ERR_NAME_NOT_RESOLVED|ECONNREFUSED|ECONNRESET|ENOTFOUND|EAI_AGAIN|ETIMEDOUT|EHOSTUNREACH|ENETUNREACH|socket hang up|getaddrinfo|Name or service not known|Temporary failure in name resolution|No address associated with hostname|No route to host|Network is unreachable|Connection refused|Connection reset|Connection aborted|Remote end closed|RemoteDisconnected|\[Errno\s?-?\d+\]|urlopen error/i.test(reason)) return prefix + '网络连接失败（请检查网络连接或稍后重试）';
      if (reason === '服务暂时不可用') return prefix + '服务暂时不可用，请稍后重试';
      const http = /\bHTTP(?: Error)?\s*([1-5]\d{2})\b/i.exec(reason);
      return prefix + (http ? 'HTTP ' + http[1] : '请求失败，请稍后重试');
    }
    function healthOverview(rows, scope = SOURCE_META) {
      const byId = new Map(rows.map(row => [row.id, row]));
      const checked = scope.map(meta => byId.get(meta.id)).filter(row => row && typeof row.ok === 'boolean');
      const failed = checked.filter(row => !row.ok);
      return { failed, ok: checked.length - failed.length, missing: scope.length - checked.length };
    }
    function healthDetailText(source) {
      if (!source.ok) return publicSourceText(source.detail.trim());
      return /^镜像 [a-z0-9.-]{1,253} 可用$/i.test(source.detail) || source.detail === '可用（HTML 回退）'
        ? source.detail : '可用';
    }
    function healthResultText(source) {
      const detail = healthDetailText(source);
      if (/^HTTP 5\d\d$/.test(detail)) return '来源服务异常（' + detail + '）';
      if (/^HTTP 4\d\d$/.test(detail)) return '来源请求异常（' + detail + '）';
      return detail;
    }
    function healthTime(value) {
      return typeof value === 'string' && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,3})?Z$/.test(value)
        && Number.isFinite(Date.parse(value)) ? value : null;
    }
    // 只替换本次实际选中并完成的记录。旧版 Host 只提供报告时间，复测时不能覆盖其他行的时间。
    function mergeHealthReport(previous, report, targets) {
      const byId = new Map((previous?.sources || []).map(row => [row.id, row]));
      const received = new Set();
      const checkedAt = healthTime(report.checkedAt) || new Date().toISOString();
      for (const row of report.sources) {
        if (!targets.includes(row.id) || typeof row.ok !== 'boolean' || row.aborted || row.cancelled
          || (!row.ok && /^(请求)?已取消$/.test(row.detail.trim()))) continue;
        if (received.has(row.id)) throw new Error('健康检测响应格式异常');
        received.add(row.id);
        byId.set(row.id, { ...row, checkedAt:healthTime(row.checkedAt) || checkedAt });
      }
      const sources = SOURCE_IDS.map(id => byId.get(id)).filter(Boolean);
      return { sources, partial:!!report.partial || sources.some(s => s.timeout === true) };
    }
    // 阶段 93：源健康检测响应校验。HTTP 200 不等于载荷可用（代理/门户错误页可能返回
    // HTML，接口异常也可能返回数组、字符串或畸形 sources）。渲染处直接读取
    // healthReport.sources.map / s.id / s.detail，畸形载荷会让整个设置面板崩溃；
    // 这里只放行结构完整的报告，其余交给 runHealthCheck 抛中文「响应格式异常」。
    function parseHealthPayload(data) {
      if (!data || typeof data !== 'object' || Array.isArray(data)) return null;
      if (!Array.isArray(data.sources)) return null;
      for (let i = 0; i < data.sources.length; i += 1) {
        const s = data.sources[i];
        if (!s || typeof s !== 'object' || Array.isArray(s)) return null;
        if (typeof s.id !== 'string' || !s.id.trim()) return null;
        if (typeof s.label !== 'string' || !s.label.trim()) return null;
        if (typeof s.detail !== 'string') return null;
        if (typeof s.latencyMs !== 'number' || !Number.isFinite(s.latencyMs)) return null;
      }
      return data;
    }
    // 阶段 94：搜索响应载荷归一。HTTP 200 不等于结构可用（代理错误页、异常宿主或自定义源
    // 都可能返回畸形 JSON）：results 必须是数组，只保留其中的普通对象并二次清洗做种数
    // （CLM 单源页直接进入渲染，null/原始值会中断列表）；errors 收敛为 [{source?, code?, message}]，
    // 非数组 / 空元素 / 空消息全部丢弃，避免 (data.errors || []).map/filter 抛 TypeError
    // 把本来有效的整源结果丢弃并显示出英文内部异常。
    function normalizeSearchPayload(data) {
      if (!data || typeof data !== 'object' || Array.isArray(data)) return null;
      if (!Array.isArray(data.results)) return null;
      const results = [];
      for (let i = 0; i < data.results.length; i += 1) {
        const r = data.results[i];
        if (r && typeof r === 'object' && !Array.isArray(r)) results.push(cleanPeerFields(r));
      }
      const errors = [];
      if (Array.isArray(data.errors)) {
        for (let i = 0; i < data.errors.length; i += 1) {
          const e = data.errors[i];
          if (typeof e === 'string') {
            const text = e.trim();
            if (text) errors.push({ message: text });
            continue;
          }
          if (!e || typeof e !== 'object' || Array.isArray(e)) continue;
          if (typeof e.message !== 'string' || !e.message.trim()) continue;
          const norm = { message: e.message.trim() };
          if (typeof e.source === 'string' && e.source) norm.source = e.source;
          if (typeof e.code === 'string' && e.code) norm.code = e.code;
          errors.push(norm);
        }
      }
      return Object.assign({}, data, { results: results, errors: errors });
    }

    function loadPageSize() {
      const n = parseInt(loadStr('bt-page-size', ''), 10);
      return PAGE_SIZES.indexOf(n) >= 0 ? n : DEFAULT_PAGE_SIZE;
    }
    function loadViewMode() {
      const v = loadStr('bt-view-mode', 'card');
      return v === 'compact' ? 'compact' : 'card';
    }
    // 页面排列、网格列数和旧版的卡片密度相互独立。只在用户点选时写入对应键。
    const PAGE_LAYOUTS = {
      search: { label: '搜索结果', mode: 'bt-search-layout', columns: 'bt-search-grid-columns' },
      fav: { label: '收藏', mode: 'bt-fav-layout', columns: 'bt-fav-grid-columns' },
    };
    const ITEM_GAP = 8;
    function loadPageLayouts() {
      const pages = {};
      for (const [id, keys] of Object.entries(PAGE_LAYOUTS)) {
        const raw = loadStr(keys.columns, '2');
        pages[id] = {
          mode: loadStr(keys.mode, 'list') === 'grid' ? 'grid' : 'list',
          columns: /^[2-5]$/.test(raw) ? Number(raw) : 2,
        };
      }
      return pages;
    }
    function loadFavSort() {
      const v = loadStr('bt-fav-sort', 'recent');
      return FAV_SORT_OPTIONS.some((o) => o[0] === v) ? v : 'recent';
    }
    function loadFiltersOpen() {
      return loadStr('bt-filters-open', '0') === '1';
    }
    // 未明确设置时继续沿用旧版的最后一次手动选择，不在升级、挂载或读取失败时写回。
    const AUTO_HIDE_BARS = 'bt-auto-hide-bars';
    const DEFAULT_COLLAPSE = 'bt-default-collapse-filters';
    const DEFAULT_SEARCH_SORT = 'bt-default-search-sort';
    function loadDefaultCollapse() {
      const raw = loadStr(DEFAULT_COLLAPSE, '');
      return raw === '1' ? true : raw === '0' ? false : null;
    }
    function readSearchSort(raw) {
      const value = raw === 'time' ? 'date' : raw;
      return SORT_OPTIONS.some(([id]) => id === value) ? value : null;
    }
    const searchSortValue = sort => sort === 'date' ? 'time' : sort;
    // 只在三个键都不存在时使用默认范围。旧键只保留仍可使用的选择，显式保存时才写 v4。
    function loadEnabledSources() {
      for (const key of [ENABLED_SOURCES_KEY, LEGACY_ENABLED_SOURCES_KEY, 'bt-enabled-sources']) {
        const raw = localStorage.getItem(key);
        if (raw == null) continue;
        let ids;
        try { ids = JSON.parse(raw); } catch (e) { ids = null; }
        if (!Array.isArray(ids) || ids.some(id => typeof id !== 'string')) {
          return { enabled: [], issue: '来源设置已损坏，请重新读取或重新选择并保存' };
        }
        const enabled = [...new Set(ids.filter(id => SOURCE_IDS.includes(id)))];
        return { enabled, issue: enabled.length ? '' : '来源设置中没有可用选择，请重新选择并保存' };
      }
      return { enabled: DEFAULT_ALL_SOURCES.slice(), issue: '' };
    }

    function loadMirrors() {
      const raw = localStorage.getItem('bt-clm-mirrors');
      return cleanMirrors(raw || '');
    }
    // 与 Host configuredMirrors / sanitizeMirrorHost 同步，仅接受最多六个公网域名。
    function cleanMirrors(value) {
      if (!value.trim()) return DEFAULT_MIRRORS;
      const hosts = new Set();
      for (const part of value.trim().split(/[\s,;]+/).filter(Boolean)) {
        const host = part.toLowerCase().replace(/^https?:\/\//, '').replace(/\/+$/, '');
        if (!/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\.[a-z]{2,24}$/.test(host)
          || /\.(?:local|internal|lan|home|corp|arpa|localhost)$/.test(host)) return null;
        hosts.add(host);
      }
      return hosts.size && hosts.size <= 6 ? [...hosts].join(', ') : null;
    }
    function loadNetworkSettings() {
      try {
        const { enabled, issue } = loadEnabledSources();
        const mirrors = loadMirrors();
        return { enabled, mirrors, issue: issue || (mirrors ? '' : '来源设置中的磁力猫镜像无效，请修正或恢复默认镜像') };
      } catch (e) {
        return { enabled: [], mirrors: null, readOnly: true, issue: '来源设置读取失败，请恢复本地存储权限后重新读取' };
      }
    }

    // 先验证两项，再保存并回读核对。第二项失败时只回滚本次仍未被其他窗口更改的值。
    function storeNetworkSettings(previous, enabled, mirrors) {
      const current = loadNetworkSettings();
      if (current.readOnly || previous.issue !== current.issue || previous.mirrors !== current.mirrors
        || previous.enabled.join(',') !== current.enabled.join(',')) return 'unverified';
      const changes = [[ENABLED_SOURCES_KEY, JSON.stringify(enabled)], ['bt-clm-mirrors', mirrors]];
      const written = [];
      try {
        const pending = changes.map(([key, value]) => [key, value, localStorage.getItem(key)]);
        for (const [key, value, old] of pending) {
          if (old === value) continue;
          localStorage.setItem(key, value);
          written.push([key, value, old]);
          if (localStorage.getItem(key) !== value) throw new Error();
        }
        return 'saved';
      } catch (e) {
        let restored = true;
        for (const [key, value, old] of written.reverse()) {
          try {
            const now = localStorage.getItem(key);
            if (now === old) continue;
            if (now !== value) { restored = false; continue; }
            if (old == null) localStorage.removeItem(key);
            else localStorage.setItem(key, old);
            if (localStorage.getItem(key) !== old) restored = false;
          } catch (ignored) { restored = false; }
        }
        return restored ? 'failed' : 'unverified';
      }
    }
    function loadDefaultSort() {
      const s = loadStr('bt-sort', 'date');
      return SORT_OPTIONS.some((o) => o[0] === s) ? s : 'date';
    }
    function loadSortOrder() {
      return loadStr('bt-sort-order', 'desc') === 'asc' ? 'asc' : 'desc';
    }
    function loadGrabbedList() {
      const arr = loadJson(GRABBED_KEY, []);
      if (!Array.isArray(arr)) return [];
      return arr.filter((x) => typeof x === 'string' && x).slice(-MAX_GRABBED);
    }
    function loadAppendTrackers() {
      return loadStr('bt-append-trackers', '1') !== '0';
    }
    function readFavoriteTags() {
      let raw, arr;
      try {
        raw = localStorage.getItem(FAVORITE_TAGS_KEY);
        arr = raw == null ? [] : JSON.parse(raw);
      } catch { /* 读失败和损坏内容不能当作空标签写回 */ }
      if (!Array.isArray(arr)) return { items: [], issue: '无法读取收藏标签，已保留原数据' };
      const items = [], seen = new Set();
      for (const word of arr) {
        const clean = typeof word === 'string' ? word.trim() : '';
        if (!clean || seen.has(clean.toLowerCase())) continue;
        seen.add(clean.toLowerCase());
        items.push(clean);
        if (items.length >= MAX_FAVORITE_TAGS) break;
      }
      return { items, raw };
    }

    // 从取得锁到写后复核均为同步操作。旧版宿主无锁时仍要复读与校验。
    function withCollectionLock(key, run, refused) {
      try {
        if (typeof navigator !== 'undefined' && navigator.locks?.request) {
          return navigator.locks.request(key, run).catch(refused);
        }
      } catch { return refused(); }
      return run();
    }

    const B32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
    function base32ToHex(token) {
      if (!/^[a-zA-Z2-7]{32}$/.test(String(token || ''))) return null;
      let bits = '';
      for (const ch of String(token).toUpperCase()) {
        const idx = B32.indexOf(ch);
        if (idx < 0) return null;
        bits += idx.toString(2).padStart(5, '0');
      }
      let hex = '';
      for (let i = 0; i + 8 <= bits.length; i += 8) {
        hex += parseInt(bits.slice(i, i + 8), 2).toString(16).padStart(2, '0');
      }
      return hex.length === 40 ? hex.toLowerCase() : null;
    }
    function normalizeHash(raw) {
      // 与 Android HashAndFormat.normalizeInfoHash 对齐：去掉 urn:btih: 前缀；
      // 40 位 hex → 小写，32 位 base32 → 40 位 hex；全零（含全 A 的 base32）与非法值一律拒绝。
      const s = String(raw == null ? '' : raw).trim().replace(/^urn:btih:/i, '').trim();
      let hex = null;
      if (/^[0-9a-fA-F]{40}$/.test(s)) hex = s.toLowerCase();
      else if (/^[a-zA-Z2-7]{32}$/.test(s)) hex = base32ToHex(s);
      return hex && !/^0{40}$/.test(hex) ? hex : null;
    }
    function decodeMagnetPart(v) {
      try { return decodeURIComponent(String(v)); } catch (e) { return null; }
    }
    // 只读取查询串里的 xt 参数（按 & 分段、key=value、分别安全 decode）；
    // dn / tr / xl 等参数即使包含 "btih:" 文本也不会被当成哈希。
    // 带 ? 时只解析 ? 之后的内容；不带 ? 时把整串当查询串（供非 magnet 前缀的字符串兜底提取）。
    function magnetXtParams(magnet) {
      const s = String(magnet == null ? '' : magnet).trim();
      const q = s.indexOf('?');
      const query = q >= 0 ? s.slice(q + 1) : s;
      const hashAt = query.indexOf('#');
      const body = hashAt >= 0 ? query.slice(0, hashAt) : query;
      const out = [];
      for (const seg of body.split('&')) {
        if (!seg) continue;
        const eq = seg.indexOf('=');
        const rawKey = eq >= 0 ? seg.slice(0, eq) : seg;
        const key = decodeMagnetPart(rawKey);
        if (key == null || key.toLowerCase() !== 'xt') continue;
        out.push(decodeMagnetPart(eq >= 0 ? seg.slice(eq + 1) : ''));
      }
      return out;
    }
    // 解析单个 xt 值：urn:btih:<40hex|32base32>（规范化非全零）、v2 纯 sha2-256 multihash
    // urn:btmh:1220<64hex>（大小写不敏感、全零拒绝，与桌面 magnetXtKind 一致）、旧式 urn:sha1:<40hex>。
    // 返回 { ok, btih }；btih 为规范化后的 40 位小写 hex（非 btih 形式为 null）。
    function parseXtValue(value) {
      if (typeof value !== 'string') return { ok: false, btih: null };
      const v = value.trim();
      if (/^urn:btih:/i.test(v)) {
        const h = normalizeHash(v);
        return h ? { ok: true, btih: h } : { ok: false, btih: null };
      }
      const btmh = /^urn:btmh:1220([0-9a-f]{64})$/i.exec(v);
      if (btmh && !/^0{64}$/.test(btmh[1])) {
        return { ok: true, btih: null, v2: btmh[1].toLowerCase() };
      }
      if (/^urn:sha1:[0-9a-f]{40}$/i.test(v) && !/^urn:sha1:0{40}$/i.test(v)) {
        return { ok: true, btih: null };
      }
      return { ok: false, btih: null };
    }
    // 检查全部 xt 后再决策。坏值不能掩盖后续的不同合法值，且绝不把坏链透传给客户端。
    const CONFLICT_IDENTITY = { conflict: true, hash: null, v2: null, magnet: null };
    function resourceIdentity(row) {
      if (row && row.identityConflict === true) return CONFLICT_IDENTITY;
      let declared = null;
      for (const key of ['infoHash', 'hash', 'info_hash', 'infohash']) {
        if (!row || typeof row[key] !== 'string') continue;
        const value = normalizeHash(row[key]);
        if (value && declared && declared !== value) return CONFLICT_IDENTITY;
        if (value) declared = value;
      }
      const own = safeMagnet(row && row.magnet);
      const values = magnetXtParams(row && row.magnet);
      let hash = null, v2 = null;
      let usable = !!own && values.length > 0, invalidHash = false;
      for (const value of values) {
        const xt = parseXtValue(value);
        if (!xt.ok) {
          usable = false;
          if (value == null || /^urn:btih:/i.test(value.trim())) invalidHash = true;
        } else if (xt.btih) {
          if ((hash && hash !== xt.btih) || (declared && declared !== xt.btih)) return CONFLICT_IDENTITY;
          hash = xt.btih;
        } else if (xt.v2) {
          if (v2 && v2 !== xt.v2) return CONFLICT_IDENTITY;
          v2 = xt.v2;
        }
      }
      // 仅有 v2 的原链无法证明与独立声明的 v1 属于同一资源。
      if (declared && !hash && v2) return CONFLICT_IDENTITY;
      return {
        conflict: false,
        hash: declared || (invalidHash ? null : hash),
        v2: usable ? v2 : null,
        magnet: usable && (!declared || hash) ? own : null,
      };
    }

    // 部分失败时旧卡会参与下一轮重试。仅在内存中关联原混合标识，避免重复返回其中一条时解除冲突。
    const blockedPairs = new WeakMap();

    // 同一批混合链接必须一一对应，两个方向都检查。先识别再合并，避免污染独立的纯 v1/v2 记录。
    function groupIdentities(rows) {
      const identities = rows.map(resourceIdentity);
      const byV1 = new Map(), byV2 = new Map();
      for (const [i, identity] of identities.entries()) {
        const { hash, v2 } = blockedPairs.get(rows[i]) || identity;
        if (!hash || !v2) continue;
        byV1.set(hash, byV1.has(hash) && byV1.get(hash) !== v2 ? null : v2);
        byV2.set(v2, byV2.has(v2) && byV2.get(v2) !== hash ? null : hash);
      }
      return identities.map(id => id.hash && id.v2 && (!byV1.get(id.hash) || !byV2.get(id.v2))
        ? CONFLICT_IDENTITY : id);
    }

    // 只清理用于展示和传输的副本。冲突标记跨聚合、重试和重复校验保留。
    function checkedResource(row, identity = resourceIdentity(row)) {
      if (identity.conflict) {
        const masked = { ...row, identityConflict: true, infoHash: null, magnet: null, torrent: null, href: null };
        for (const key of ['hash', 'info_hash', 'infohash', 'magnet_url', 'magnetUrl', 'url']) delete masked[key];
        const pair = blockedPairs.get(row) || resourceIdentity(row);
        if (pair.hash && pair.v2) blockedPairs.set(masked, { hash: pair.hash, v2: pair.v2 });
        conflictKeys.set(masked, conflictKey(row));
        return masked;
      }
      return { ...row, infoHash: identity.hash, magnet: identity.magnet };
    }
    // 把孤立代理项替换为 U+FFFD（正常代理对 / emoji 保持不变），避免 encodeURIComponent 抛 URIError。
    function wellFormedText(str) {
      const s = String(str == null ? '' : str);
      let out = '';
      for (let i = 0; i < s.length; i += 1) {
        const c = s.charCodeAt(i);
        if (c >= 0xD800 && c <= 0xDBFF) {
          const d = s.charCodeAt(i + 1);
          if (d >= 0xDC00 && d <= 0xDFFF) {
            out += s.charAt(i) + s.charAt(i + 1);
            i += 1;
          } else {
            out += '\uFFFD';
          }
        } else if (c >= 0xDC00 && c <= 0xDFFF) {
          out += '\uFFFD';
        } else {
          out += s.charAt(i);
        }
      }
      return out;
    }
    // 阶段 35：标题统一空白（与 sources.js normalizeTitle、桌面 / Android 一致）。
    // 去首尾 Unicode White_Space，并把连续空白折叠为单个 ASCII 空格；只用于标题与本地构造的 dn。
    function normalizeTitle(value) {
      const s = String(value == null ? '' : value).replace(/[\t\n\v\f\r \u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+/g, ' ');
      return s.replace(/^ /, '').replace(/ $/, '');
    }
    // 阶段114：Host 与独立客户端共用同一规则，繁简表同步 Android HashAndFormat。
    const PRECISE_CHARS = {
      偽:'伪', 蓮:'莲', 畫:'画', 進:'进', 擊:'击', 貓:'猫', 動:'动', 語:'语', 雙:'双', 簡:'简',
      劇:'剧', 場:'场', 國:'国', 學:'学', 輩:'辈', 園:'园', 樂:'乐', 視:'视', 頻:'频', 載:'载',
      資:'资', 檔:'档', 錄:'录', 選:'选', 總:'总', 漢:'汉', 體:'体', 廣:'广', 準:'准', 連:'连',
      遊:'游', 戲:'戏', 終:'终', 戰:'战', 龍:'龙', 劍:'剑', 戀:'恋', 愛:'爱', 夢:'梦', 風:'风',
      雲:'云', 電:'电', 腦:'脑', 網:'网', 級:'级', 隊:'队', 奧:'奥',
    };
    function buildPreciseMatcher(query) {
      const literal = text => String(text || '').normalize('NFKC').toLowerCase();
      const normalize = text => text.replace(/[\u4e00-\u9fff]/g, ch => PRECISE_CHARS[ch] || ch)
        .replace(/[._\-\[\]()（）【】《》·:\s\u0085]+/g, ' ').trim();
      const raw = literal(query).trim();
      const terms = [...new Set(normalize(raw).split(' ').filter(Boolean))];
      // 纯分隔符仍按字面查找，不能因切词为空而放行所有结果。
      if (!terms.length) return row => literal(row.title).includes(raw);
      const tokens = terms.map(term => ({
        term, compact: /^[a-z0-9\u4e00-\u9fff\u3400-\u4dbf\u3040-\u30ff]{2,}$/.test(term),
      }));
      return row => {
        const title = normalize(literal(row.title));
        let joined;
        return tokens.every(({ term, compact }) => {
          if (title.includes(term)) return true;
          if (!compact) return false;
          if (joined === undefined) joined = title.replace(/ /g, '');
          return joined.includes(term);
        });
      };
    }
    // 冲突行没有可用于持久化的资源身份。使用记录自身的临时键，不与相同来源、编号的正常行或其他冲突共用。
    const conflictKeys = new WeakMap();
    let conflictSerial = 0;
    function conflictKey(row) {
      if (!conflictKeys.has(row)) conflictKeys.set(row, 'conflict:' + (++conflictSerial));
      return conflictKeys.get(row);
    }
    // 仅在无可信哈希时使用来源与旧标识。比较用的规范化不得改写用户的标题或来源。
    function legacyFavoriteFields(row) {
      const original = value => (typeof value === 'string' || Number.isFinite(value)) && String(value).trim() ? String(value) : '';
      return {
        source: original(row?.source) || 'legacy',
        id: original(row?.id) || original(row?.href) || original(row?.title),
      };
    }
    function legacyItemKey(row) {
      const { source, id } = legacyFavoriteFields(row);
      const fold = value => value.trim().normalize('NFKC').toLowerCase();
      return 'i:' + JSON.stringify([fold(source), fold(id)]);
    }
    function itemKey(r) {
      const { hash, v2, conflict } = resourceIdentity(r);
      if (conflict) return conflictKey(r);
      if (hash) return 'h:' + hash;
      if (v2) return 'v2:' + v2;
      return legacyItemKey(r);
    }
    // 重试期间按原展示位置保留旧卡。无哈希记录与 mergeByHash 一样按来源分隔。
    function retryItemKey(row) {
      return itemKey(row);
    }
    function retryItems(items, previous, error, limit) {
      // 空标题仍可能带可复制的磁力链接或 InfoHash。
      const valid = items.filter(row => (typeof row?.title === 'string' && normalizeTitle(row.title)) || magnetForItem(row));
      if (!error) {
        if (items.length && !valid.length) throw new Error('返回格式异常');
        const identities = groupIdentities(valid);
        return { items: valid.map((r, i) => checkedResource(r, identities[i])), partialCount: 0 };
      }
      if (!valid.length) return { items: previous, partialCount: 0 };
      // 磁力猫单页优先本次结果，旧卡只补空位。多源流式仍按原顺序合并。
      const current = mergeByHash(valid);
      const combined = previous.length
        ? mergeByHash(limit ? valid.concat(previous) : previous.concat(valid)) : current;
      const displayed = limit ? combined.slice(0, limit) : combined;
      const partialCount = Math.min(current.length, displayed.length);
      return { items: displayed, partialCount, retainedCount: displayed.length - partialCount };
    }
    // 稳定列表 key：以 itemKey 为基准（重排 / 删项后仍跟随同一条目），
    // 只有真正重复的条目才按出现次序追加 #2 / #3，避免 React 因下标变化重挂载卡片。
    function stableItemKeys(items, prefix) {
      const seen = new Map();
      return (items || []).map((r) => {
        const base = itemKey(r);
        const n = (seen.get(base) || 0) + 1;
        seen.set(base, n);
        return (prefix || '') + (n === 1 ? base : base + '#' + n);
      });
    }
    function safeMagnet(url) {
      const s = String(url || '').trim();
      return /^magnet:\?/i.test(s) ? s : null;
    }
    // 与 Android HashAndFormat.magnetOf(infoHash, name) 对齐：仅由规范化后的 40 位小写 hex
    // 构造 magnet:?xt=urn:btih:<hex>[&dn=<encodeURIComponent(标题.trim())>]，标题为空不带 dn；
    // 不接受任意 URL / 非法哈希，也不在此追加 tracker（由 enrichMagnet 按设置追加）。
    // 标题先做 well-formed 处理（孤立代理项 → U+FFFD），正常字符与 emoji 的编码保持不变。
    function magnetFromHash(rawHash, title) {
      const hash = normalizeHash(rawHash);
      if (!hash) return null;
      // 阶段 35：本地构造的 dn 使用规范标题；上游完整 magnet 由 resourceIdentity 原样保留、不经过这里。
      const name = wellFormedText(normalizeTitle(title));
      let encoded = '';
      if (name) {
        try { encoded = encodeURIComponent(name); } catch (e) { encoded = encodeURIComponent(name.replace(/[\uD800-\uDFFF]/g, '\uFFFD')); }
      }
      return 'magnet:?xt=urn:btih:' + hash + (encoded ? '&dn=' + encoded : '');
    }
    // 统一磁力入口：合法原始 r.magnet 原样优先（不改写参数顺序 / 内容）；
    // 缺失或非法时用合法 r.infoHash，再退到从 r.magnet 中安全提取的合法 btih。
    function magnetForItem(r, identity = resourceIdentity(r)) {
      return identity.magnet || magnetFromHash(identity.hash, r && r.title);
    }
    function safeHttp(url) {
      const s = String(url || '').trim();
      return /^https?:\/\//i.test(s) ? s : null;
    }

    function fmtSize(bytes) {
      if (bytes == null || isNaN(Number(bytes))) return '未知大小';
      const u = ['B', 'KB', 'MB', 'GB', 'TB'];
      let i = 0;
      let n = Number(bytes);
      while (n >= 1024 && i < u.length - 1) { n /= 1024; i += 1; }
      return (i === 0 ? Math.round(n) : n.toFixed(1)) + ' ' + u[i];
    }
    function pad(n) { return n < 10 ? '0' + n : '' + n; }
    function timeOf(v) {
      const t = new Date(v || 0).getTime();
      return isNaN(t) ? 0 : t;
    }
    function fmtDate(iso) {
      if (!iso) return '未知时间';
      const d = new Date(iso);
      if (isNaN(d.getTime())) return String(iso);
      return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());
    }

    function seederTier(v) {
      const n = cleanPeerCount(v);
      if (n !== null) return n > 0 ? 2 : 0;
      return 1;
    }
    function seederTierAsc(v) {
      const n = cleanPeerCount(v);
      if (n !== null) return n > 0 ? 2 : 1;
      return 0;
    }
    function sortList(list, sort, order = 'desc') {
      const arr = (list || []).slice();
      const asc = order === 'asc';
      if (sort === 'size') {
        arr.sort((a, b) => {
          const ha = typeof a.size === 'number' && isFinite(a.size);
          const hb = typeof b.size === 'number' && isFinite(b.size);
          if (ha !== hb) return ha ? -1 : 1;
          if (ha && hb && a.size !== b.size) return asc ? (a.size - b.size) : (b.size - a.size);
          return timeOf(b.createdAt) - timeOf(a.createdAt);
        });
      } else if (sort === 'name') {
        arr.sort((a, b) => {
          const cmp = String(a.title || '').localeCompare(String(b.title || ''));
          return asc ? cmp : -cmp;
        });
      } else if (sort === 'seeders') {
        arr.sort((a, b) => {
          const ta = asc ? seederTierAsc(a.seeders) : seederTier(a.seeders);
          const tb = asc ? seederTierAsc(b.seeders) : seederTier(b.seeders);
          if (tb !== ta) return tb - ta;
          if (ta === 2 && b.seeders !== a.seeders) return asc ? (a.seeders - b.seeders) : (b.seeders - a.seeders);
          return timeOf(b.createdAt) - timeOf(a.createdAt);
        });
      } else {
        arr.sort((a, b) => {
          const ta = timeOf(a.createdAt);
          const tb = timeOf(b.createdAt);
          const ha = ta > 0;
          const hb = tb > 0;
          if (ha !== hb) return ha ? -1 : 1;
          if (ha && hb && ta !== tb) return asc ? (ta - tb) : (tb - ta);
          return 0;
        });
      }
      return arr;
    }

    // 收藏排序用的数值归一化：只有有限数值（或可转成有限数值的字符串）才算已知，
    // null / undefined / 空串 / NaN / Infinity 一律视为「未知」沉底。
    function favSortNumber(v) {
      if (typeof v === 'number') return isFinite(v) ? v : null;
      if (typeof v === 'string' && v.trim() !== '') {
        const n = Number(v);
        return isFinite(n) ? n : null;
      }
      return null;
    }
    // 收藏做种数排序：在通用数值归一之上再做 0..10,000,000 校验。
    // 旧收藏中残留的 ~2^32 溢出、负值、NaN/Infinity 一律按未知沉底（只读归一，不改写收藏存储）。
    function favPeerSortNumber(v) {
      const n = favSortNumber(v);
      return n !== null && n >= 0 && n <= MAX_PEER_COUNT ? n : null;
    }
    // 收藏排序纯函数：始终返回新数组，不改动传入的 favorites（recent 也返回副本）。
    // title 用 zh-CN 排序且忽略大小写/重音；size / seeders 按数值降序、未知值始终沉底；
    // 相等（或同为未知）的条目保持原有相对次序（Array.prototype.sort 为稳定排序）。
    function sortFavorites(list, sort) {
      const arr = (list || []).slice();
      if (sort === 'title') {
        arr.sort((a, b) => String((a && a.title) || '').localeCompare(String((b && b.title) || ''), 'zh-CN', { sensitivity: 'base' }));
      } else if (sort === 'size' || sort === 'seeders') {
        arr.sort((a, b) => {
          const numOf = sort === 'seeders' ? favPeerSortNumber : favSortNumber;
          const va = numOf(a && a[sort]);
          const vb = numOf(b && b[sort]);
          if (va === null || vb === null) {
            if (va === null && vb === null) return 0;
            return va === null ? 1 : -1;
          }
          return vb - va;
        });
      }
      return arr;
    }

    function enrichMagnet(magnet, enabled) {
      if (!enabled || !magnet || typeof magnet !== 'string' || magnet.indexOf('magnet:?') !== 0) {
        return magnet;
      }
      const seen = new Set();
      const trRegex = /[&?]tr=([^&]*)/gi;
      let m;
      let trCount = 0;
      while ((m = trRegex.exec(magnet)) !== null) {
        trCount += 1;
        let dec = m[1];
        try { dec = decodeURIComponent(m[1]); } catch (e) { /* 忽略 */ }
        seen.add(dec.toLowerCase());
      }
      let out = magnet;
      for (const tr of PUBLIC_TRACKERS) {
        if (trCount >= 10) break;
        if (seen.has(tr.toLowerCase())) continue;
        const addition = '&tr=' + encodeURIComponent(tr);
        if (out.length + addition.length > 1800) break;
        out += addition;
        seen.add(tr.toLowerCase());
        trCount += 1;
      }
      return out;
    }

    const specTagCache = new Map();
    const SPEC_TAG_RULES = [
      [/\b(?:2160p|4k|uhd)\b/i, '4K'],
      [/\b1080[pi]\b/i, '1080p'],
      [/\b720[pi]\b/i, '720p'],
      [/\b(?:hevc|x265|h\.?265)\b/i, 'HEVC'],
      [/\bav1\b/i, 'AV1'],
      [/\b10-?bit\b/i, '10bit'],
      [/\bremux\b/i, 'Remux'],
      [/\b(?:bd-?rip|blu-?ray)\b/i, 'BDRip'],
      [/\bweb-?(?:dl|rip)\b/i, 'WEB-DL'],
      [/\bhdr(?:10)?\b|dolby\s*vision|\bdv\b/i, 'HDR'],
      [/简繁|繁简|双语|\bchs\b|\bcht\b|中字/i, '简繁'],
    ];
    function extractSpecTags(title) {
      const key = String(title || '');
      if (!key) return [];
      if (specTagCache.has(key)) return specTagCache.get(key);
      const tags = [];
      for (const [re, label] of SPEC_TAG_RULES) {
        if (tags.length >= 4) break;
        if (re.test(key) && tags.indexOf(label) < 0) tags.push(label);
      }
      if (specTagCache.size >= 1000) specTagCache.clear();
      specTagCache.set(key, tags);
      return tags;
    }

    function matchesSizeRange(r, range) {
      if (range === 'all') return true;
      if (typeof r.size !== 'number' || !isFinite(r.size)) return false;
      const GB = 1024 * 1024 * 1024;
      if (range === 'lt1g') return r.size < GB;
      if (range === '1to5g') return r.size >= GB && r.size < 5 * GB;
      if (range === '5to20g') return r.size >= 5 * GB && r.size < 20 * GB;
      if (range === 'gt20g') return r.size >= 20 * GB;
      return true;
    }
    function matchesTimeRange(r, range) {
      if (range === 'all') return true;
      const t = timeOf(r.createdAt);
      if (!t) return false;
      const age = Date.now() - t;
      const DAY = 86400000;
      if (range === '1d') return age <= DAY;
      if (range === '7d') return age <= 7 * DAY;
      if (range === '30d') return age <= 30 * DAY;
      if (range === '365d') return age <= 365 * DAY;
      return true;
    }

    // 轻量并发限流队列：最多 limit 路并发，逐项完成后按序回填，保持流式到达不阻塞连接池。
    async function mapLimit(items, limit, fn, signal) {
      const out = new Array(items.length);
      let cursor = 0;
      const worker = async () => {
        while (cursor < items.length) {
          if (signal && signal.aborted) break;
          const index = cursor;
          cursor += 1;
          out[index] = await fn(items[index], index);
        }
      };
      const size = Math.max(1, Math.min(limit, items.length));
      await Promise.all(Array.from({ length: size }, () => worker()));
      return out;
    }

    // 阶段 35：三端统一 fileType 规范（bt-local-build-phase35/FILETYPE-SPEC.md）。
    // 与 Host sources.js detectFileType / 桌面 index.html / Android 同一判定顺序与集合；
    // 插件面板返回值保持 doc / app / ''（未知）。
    function detectFileType(item) {
      if (!item || typeof item !== 'object') return '';
      const fmt = normalizeTitle(item.format).toLowerCase();
      const title = normalizeTitle(item.title).toLowerCase();
      const cat = normalizeTitle(item.type).toLowerCase();
      const VIDEO_CATS = { '动画': 1, '电影': 1, '剧集': 1, '日剧': 1, '特摄': 1, 'raw': 1, '合集': 1 };
      const IMAGE_EXT = 'jpeg|jpg|png|gif|webp|bmp|tiff|psd|heic|avif|svg|ico|raw';
      const AUDIO_EXT = 'flac|mp3|wav|aac|ape|alac|ogg|opus|m4a|wma|dsf|dff';
      const DOC_EXT = 'pdf|epub|mobi|azw3|djvu|txt|doc|docx|ppt|pptx|xls|xlsx|rtf';
      const ARCHIVE_EXT = 'zip|rar|7z|tar|gz|bz2|xz|cbz|cbr|cab';
      const APP_EXT = 'exe|msi|apk|ipa|dmg|pkg|deb|rpm|appimage|nsp|xci|cia|vpk';
      const NON_VIDEO_EXT = [IMAGE_EXT, AUDIO_EXT, DOC_EXT, ARCHIVE_EXT, APP_EXT, 'iso'].join('|');
      const VIDEO_STRONG_EXT = 'mp4|mkv|avi|mov|m2ts';
      const VIDEO_FALLBACK_EXT = 'wmv|flv|webm|ts|mpg|mpeg|rmvb|m4v|vob';
      const hasExt = (list) => new RegExp('\\.(?:' + list + ')\\s*$', 'i').test(title);
      const VIDEO_STRONG_WORDS = /(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|4k|hevc|x265|x264|av1|bdrip|web[\s._-]?dl|webrip|remux)(?![a-z0-9])/;
      const VIDEO_FALLBACK_WORDS = /电影|剧场版|新番|全集|字幕|生肉|日剧|美剧|纪录片|合集|(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|fhd|hevc|x265|x264|h\.?265|h\.?264|av1|bdrip|web[\s._-]?dl|webrip|remux|hdtv|dvdrip|hdrip)(?![a-z0-9])/;
      const IMAGE_WORDS = /画集|写真|图包|图集|壁纸|插画|套图|相册|美图|原图|cg集|(?<![a-z0-9])(?:artbook|photobook|pixiv|fanbox|wallpapers?|images?|pictures?|gallery|cosplay|gravure)(?![a-z0-9])/;
      const AUDIO_WORDS = /无损|原声|专辑|广播剧|有声书|(?<![a-z0-9])(?:flac|mp3|wav|alac|ape|dsd|ost|soundtrack|discography|lossless|hi-?res|audiobook|podcast)(?![a-z0-9])/;
      const DOC_WORDS = /电子书|书籍|杂志|小说|轻小说|漫画|文档|教程|教材|讲义|(?<![a-z0-9])(?:pdf|epub|mobi|azw3|ebooks?|books?|novel|manga|comics?|magazine|tutorial|course|manual)(?![a-z0-9])/;
      const ARCHIVE_WORDS = /压缩包|合辑|(?<![a-z0-9])(?:zip|rar|7z|cbz|cbr|archive)(?![a-z0-9])/;
      const APP_WORDS = /软件|安装包|系统|镜像|破解|绿色版|游戏|(?<![a-z0-9])(?:ubuntu|debian|windows|macos|android|apk|exe|msi|dmg|installer|portable|repack|fitgirl|dodi|codex|plaza|gog|steam|switch|nsp|xci|ps4|ps5|software|games?)(?![a-z0-9])/;

      // 1) format 优先：普通子串，固定顺序；命中即返回，不再看 type / 标题。
      if (fmt) {
        if (/video|movie|film|tv|anime/.test(fmt)) return 'video';
        if (/image|picture|photo|pic/.test(fmt)) return 'image';
        if (/audio|music|sound/.test(fmt)) return 'audio';
        if (/archive|compress/.test(fmt)) return 'archive';
        if (/document|doc|book|ebook|pdf|text/.test(fmt)) return 'doc';
        if (/application|app|software|game|program/.test(fmt)) return 'app';
      }

      // 2) 高优先级视频：标题末尾不是任何明确非视频后缀（含 .iso），且满足强视频后缀 / 强视频词 / 视频 type。
      const videoCat = !!VIDEO_CATS[cat];
      if (!hasExt(NON_VIDEO_EXT)
        && (hasExt(VIDEO_STRONG_EXT) || VIDEO_STRONG_WORDS.test(title) || videoCat)) {
        return 'video';
      }

      // 3) 其余类型：顺序不可变。
      if (hasExt(IMAGE_EXT) || IMAGE_WORDS.test(title)) return 'image';
      if (cat === '音乐' || hasExt(AUDIO_EXT) || AUDIO_WORDS.test(title)) return 'audio';
      if (cat === '漫画' || hasExt(DOC_EXT) || DOC_WORDS.test(title)) return 'doc';
      if (hasExt(ARCHIVE_EXT) || ARCHIVE_WORDS.test(title)) return 'archive';
      if (cat === '游戏' || hasExt(APP_EXT) || APP_WORDS.test(title)) return 'app';
      if (videoCat || hasExt(VIDEO_FALLBACK_EXT) || VIDEO_FALLBACK_WORDS.test(title)) return 'video';
      return '';
    }

    function maxNullable(a, b) {
      const ha = typeof a === 'number' && isFinite(a);
      const hb = typeof b === 'number' && isFinite(b);
      if (ha && hb) return Math.max(a, b);
      return ha ? a : (hb ? b : null);
    }

    // 内容类型合并：与 Host 侧 mergeAndDedupe 使用同一策略。
    // 动画 vs 电影 / 剧集冲突时，只有来源本身足以证明动画（动漫来源类别）或标题带动画强特征才保留动画；
    // 避免旧的「1080p 即动画」式 title-based 误判覆盖明确的电影 / 剧集。
    const ANIME_AUTHORITATIVE_SOURCES = {
      animes: 1, nyaa: 1, dmhy: 1, acgnx: 1, bangumi_moe: 1, mikan: 1, tokyotosho: 1, animetosho: 1, knaben: 1, yts: 1,
    };
    // 动画强特征：中文动画词、英文独立 anime/animation/cartoon，以及常见动漫发布组；
    // 后四个 anilibria/anibaza/anidub/StudioBand 为俄语动漫字幕组或配音组，与 Host sources.js ANIME_TITLE_RE / 桌面同一套规则。
    // 阶段 32：英文 token 统一用 ASCII 边界（`_` 也算边界），`...MSubs_ToonsHub_.mkv` / `_SubsPlease_` 命中；
    // StudioBand 允许 Studio Band / studio-band / studio.band / studio_band；StudioBandit / ToonsHubX 等更长单词不命中。
    const ANIME_MERGE_TITLE_RE = /动画|動畫|卡通|(?<![a-z0-9])(?:anime|animation|cartoon|subsplease|erai[-_ ]?raws|toonshub|horriblesubs|anilibria|anibaza|anidub|studio[\s._-]*band)(?![a-z0-9])/i;
    function isTrustedAnimeRow(row) {
      if (!row || row.type !== '动画') return false;
      if (Object.prototype.hasOwnProperty.call(ANIME_AUTHORITATIVE_SOURCES, row.source)) return true;
      return ANIME_MERGE_TITLE_RE.test(String(row.title || '').toLowerCase());
    }
    function resolveMergedType(currentType, incomingType, currentTrustedAnime, incomingTrustedAnime, incomingHigher) {
      const cur = currentType && currentType !== '其他' ? currentType : '';
      const inc = incomingType && incomingType !== '其他' ? incomingType : '';
      if (!inc) return cur || '其他';
      if (!cur) return inc;
      if (cur === inc) return cur;
      const curIsAnime = cur === '动画';
      const incIsAnime = inc === '动画';
      const curIsFeature = cur === '电影' || cur === '剧集';
      const incIsFeature = inc === '电影' || inc === '剧集';
      if (curIsAnime && incIsFeature) return currentTrustedAnime ? '动画' : inc;
      if (incIsAnime && curIsFeature) return incomingTrustedAnime ? '动画' : cur;
      return incomingHigher ? inc : cur;
    }

    function mergeByHash(lists, saved = []) {
      const byHash = new Map();
      const seenNoHash = new Set();
      const out = [];
      // 「动画」的可信状态必须跟随合并后的行保留：后续更高优先级来源替换 title/source 后，
      // 不能因为标题不再带动画特征就丢掉此前已确认的可信动画（否则合并结果会依赖来源顺序）。
      const trustedAnimeRows = new WeakSet();
      const items = (lists || []).filter(raw => raw && (raw.title || magnetForItem(raw)));
      const identities = groupIdentities(saved.concat(items)).slice(saved.length);
      for (const [i, raw] of items.entries()) {
        const identity = identities[i];
        const normTitle = normalizeTitle(raw.title);
        const hash = identity.hash || identity.v2;
        const src = raw.source || 'unknown';
        const prov = raw.provider || '';
        const row = Object.assign(checkedResource(raw, identity), {
          title: normTitle,
          // 防御性清洗：任何来源/旧缓存的异常做种、下载数都按未知处理，
          // 避免 ~2^32 溢出值被当成最高做种数进入排序或快捷筛选。
          seeders: cleanPeerCount(raw.seeders),
          leechers: cleanPeerCount(raw.leechers),
          sources: Array.isArray(raw.sources) && raw.sources.length ? raw.sources.slice() : [src],
          providers: Array.isArray(raw.providers) && raw.providers.length ? raw.providers.slice() : (prov ? [prov] : []),
        });
        if (identity.conflict) {
          out.push(row);
          continue;
        }
        if (!hash) {
          const k = legacyItemKey(row);
          if (seenNoHash.has(k)) continue;
          seenNoHash.add(k);
          out.push(row);
          continue;
        }
        const cur = byHash.get(hash);
        if (!cur) {
          byHash.set(hash, row);
          if (isTrustedAnimeRow(row)) trustedAnimeRows.add(row);
          out.push(row);
          continue;
        }
        row.sources.forEach((s) => { if (cur.sources.indexOf(s) < 0) cur.sources.push(s); });
        row.providers.forEach((p) => { if (p && cur.providers.indexOf(p) < 0) cur.providers.push(p); });
        const currentTrustedAnime = trustedAnimeRows.has(cur);
        const incomingTrustedAnime = isTrustedAnimeRow(row);
        const incomingHigher = (SOURCE_PRIORITY[row.source] || 0) > (SOURCE_PRIORITY[cur.source] || 0);
        if (incomingHigher) {
          cur.title = row.title || cur.title;
          cur.source = row.source;
        }
        cur.type = resolveMergedType(cur.type, row.type, currentTrustedAnime, incomingTrustedAnime, incomingHigher);
        if (cur.type === '动画' && (currentTrustedAnime || incomingTrustedAnime)) trustedAnimeRows.add(cur);
        else if (cur.type !== '动画') trustedAnimeRows.delete(cur);
        cur.seeders = maxNullable(cur.seeders, row.seeders);
        cur.leechers = maxNullable(cur.leechers, row.leechers);
        cur.size = maxNullable(cur.size, row.size);
        if (timeOf(row.createdAt) > timeOf(cur.createdAt)) cur.createdAt = row.createdAt;
        const hasV2 = !!resourceIdentity(cur).v2;
        if (row.magnet && (!cur.magnet || (identity.v2 && !hasV2)
          || (!!identity.v2 === hasV2 && row.magnet.includes('&tr=') && !cur.magnet.includes('&tr=')))) {
          cur.magnet = row.magnet;
        }
        if (!cur.torrent && row.torrent) cur.torrent = row.torrent;
        if (!cur.href && row.href) cur.href = row.href;
        if (!cur.publisher && row.publisher) cur.publisher = row.publisher;
        if (cur.fileCount == null && row.fileCount != null) cur.fileCount = row.fileCount;
        if (!cur.format && row.format) cur.format = row.format;
      }
      return out;
    }

    function parseFilterExpr(text) {
      const tokens = String(text || '').trim().split(/\s+/).filter(Boolean);
      const pos = [];
      const neg = [];
      for (const t of tokens) {
        if (t.length > 1 && t[0] === '-') neg.push(t.slice(1).toLowerCase());
        else pos.push(t.toLowerCase());
      }
      return { pos, neg };
    }

    function matchesLocalFilter(r, expr) {
      if (!expr.pos.length && !expr.neg.length) return true;
      const hay = [
        r.title, r.publisher, r.format, r.type,
        (r.sources || []).map((s) => SOURCE_LABEL[s] || s).join(' '),
        (r.providers || []).map((p) => SOURCE_LABEL[p] || p).join(' '),
      ].filter(Boolean).join(' ').toLowerCase();
      for (const p of expr.pos) if (hay.indexOf(p) < 0) return false;
      for (const n of expr.neg) if (hay.indexOf(n) >= 0) return false;
      return true;
    }

    function highlightTitle(text, tokens) {
      const src = String(text == null ? '' : text);
      const list = (tokens || []).map((t) => String(t || '').toLowerCase()).filter(Boolean);
      if (!list.length) return src;
      const lower = src.toLowerCase();
      const ranges = [];
      for (const token of list) {
        let from = 0;
        while (from <= lower.length - token.length) {
          const idx = lower.indexOf(token, from);
          if (idx < 0) break;
          ranges.push([idx, idx + token.length]);
          from = idx + token.length;
        }
      }
      if (!ranges.length) return src;
      ranges.sort((a, b) => a[0] - b[0]);
      const merged = [];
      for (const range of ranges) {
        const last = merged[merged.length - 1];
        if (last && range[0] <= last[1]) last[1] = Math.max(last[1], range[1]);
        else merged.push(range.slice());
      }
      const out = [];
      let pos = 0;
      merged.forEach((range, i) => {
        if (range[0] > pos) out.push(src.slice(pos, range[0]));
        out.push(h('mark', {
          key: 'hl' + i,
          style: {
            background: 'rgba(250, 204, 21, 0.34)', color: 'inherit',
            borderRadius: 3, padding: '0 1px',
          },
        }, src.slice(range[0], range[1])));
        pos = range[1];
      });
      if (pos < src.length) out.push(src.slice(pos));
      return out;
    }

    function pill(text, color) {
      return h('span', {
        style: {
          display: 'inline-block', padding: '1px 7px', borderRadius: 999, fontSize: 11,
          lineHeight: '17px', color: toneText(color), background: tint(color, 0.14),
          whiteSpace: 'nowrap', fontWeight: 500,
        },
      }, text);
    }

    function copyText(text) {
      const str = String(text || '');
      if (!str) return Promise.resolve(false);
      const fallback = () => {
        try {
          const ta = document.createElement('textarea');
          ta.value = str;
          ta.style.position = 'fixed';
          ta.style.opacity = '0';
          document.body.appendChild(ta);
          ta.select();
          const ok = document.execCommand('copy');
          document.body.removeChild(ta);
          return !!ok;
        } catch (e) { return false; }
      };
      if (navigator.clipboard && navigator.clipboard.writeText) {
        return navigator.clipboard.writeText(str).then(() => true, () => fallback());
      }
      return Promise.resolve(fallback());
    }

    function favoriteKeys(rows) {
      const ids = groupIdentities(rows);
      return new Set(rows.map((item, i) => ids[i].conflict ? conflictKey(item) : itemKey(item)));
    }

    function favoriteTransferResult(verb, count, duplicates, overLimit, invalid = 0, conflicts = 0, removed = 0) {
      const details = [];
      if (duplicates) details.push('重复 ' + duplicates);
      if (overLimit) details.push('超上限 ' + overLimit);
      if (invalid) details.push('无效 ' + invalid);
      if (conflicts) details.push('资源标识冲突 ' + conflicts);
      if (removed) details.push('已移除 ' + removed);
      const skipped = duplicates + overLimit + invalid + conflicts + removed;
      return {
        success: verb + ' ' + count + ' 条' + (skipped ? '，跳过 ' + skipped + ' 条（' + details.join('，') + '）' : ''),
        tone: overLimit || invalid || conflicts || removed ? 'warn' : 'ok',
      };
    }

    // 收藏写入（新增 / 批量 / 导入）时尽量把 infoHash 规范成 40 位小写 hex
    // （Base32、urn:btih: 前缀、大写 hex 都归一）；无法归一（全零 / 非法 / 缺失）时保留原值。
    function toFavRecord(r) {
      const identity = resourceIdentity(r);
      if (identity.conflict) return null;
      return {
        id: r.id, title: r.title, type: r.type, size: r.size,
        createdAt: r.createdAt, source: r.source, provider: r.provider,
        sources: r.sources, providers: r.providers,
        magnet: identity.magnet, torrent: r.torrent, href: r.href,
        publisher: r.publisher, seeders: r.seeders, leechers: r.leechers,
        infoHash: identity.hash || r.infoHash, fileCount: r.fileCount, format: r.format,
      };
    }

    // 后台和受限宿主共用同一份解析与迁移逻辑。只处理快照，不读写 storage，也不访问网络。
    function* favoriteFileSteps(input) {
      const current = input.raw == null ? [] : JSON.parse(input.raw);
      yield;
      if (input.kind === 'export') {
        const identities = groupIdentities(current);
        // 只在导出副本中规范化可信哈希，冲突原件不改。
        const favorites = current.map((f, i) => {
          const hash = identities[i].hash;
          return hash && hash !== f.infoHash ? { ...f, infoHash: hash } : f;
        });
        yield;
        const text = JSON.stringify({ version: 1, exportedAt: input.exportedAt, favorites }, null, 2);
        return favoriteFileTooLarge(text) ? { error: '文件超过 16 MiB，未导出' } : { text };
      }
      let text = input.content;
      if (typeof text !== 'string') {
        if (!(text instanceof ArrayBuffer)) return { error: '无法读取文件' };
        if (text.byteLength > FAVORITE_FILE_LIMIT) return { error: '文件超过 16 MiB' };
        try { text = new TextDecoder('utf-8', { fatal: true }).decode(text); }
        catch { return { error: '文件不是有效的 UTF-8 文本' }; }
      }
      yield;
      const parsed = parseFavoriteBackup(text);
      if (parsed.error) return parsed;
      const candidates = [];
      for (const [i, row] of parsed.rows.entries()) {
        if (i % 128 === 0) yield;
        const candidate = migrateFavoriteRow(row);
        if (candidate) candidates.push(candidate);
      }
      const invalid = parsed.rows.length - candidates.length;
      if (!candidates.length) return { error: '未找到有效收藏条目（无效 ' + invalid + '）' };
      const remaining = Math.max(0, MAX_FAVORITES - current.length);
      const existing = favoriteKeys(current);
      const prior = new Set(input.prior);
      const additions = [];
      let duplicates = 0, removed = 0, overLimit = 0, conflicts = 0;
      yield;
      const identities = groupIdentities(current.concat(candidates));
      for (const [i, row] of candidates.entries()) {
        if (i % 64 === 0) yield;
        if (identities[current.length + i].conflict) { conflicts++; continue; }
        const clean = toFavRecord(row);
        const key = itemKey(clean);
        if (existing.has(key)) { duplicates++; continue; }
        if (prior.has(key)) { removed++; continue; }
        existing.add(key);
        if (additions.length >= remaining) { overLimit++; continue; }
        additions.push(clean);
      }
      const outcome = favoriteTransferResult('已导入', additions.length, duplicates, overLimit, invalid, conflicts, removed);
      if (!additions.length) {
        const reason = overLimit ? '收藏已满（上限 ' + MAX_FAVORITES + ' 条）' : '未导入新条目';
        return { notice: outcome.success.replace('已导入 0 条', reason) };
      }
      yield;
      const plan = { additions, outcome, serialized: JSON.stringify(additions.concat(current)) };
      if (invalid || overLimit || conflicts) {
        plan.summary = '可导入 ' + additions.length + ' 条，重复 ' + duplicates + ' 条，无效 ' + invalid +
          ' 条，资源标识冲突 ' + conflicts + ' 条，超上限 ' + overLimit + ' 条' +
          (removed ? '，已移除 ' + removed + ' 条' : '') + '。原有收藏不会被替换。';
      }
      return plan;
    }

    function favoriteWorkerMain() {
      self.onmessage = event => {
        const steps = favoriteFileSteps(event.data);
        let step;
        do { step = steps.next(); } while (!step.done);
        const result = step.value;
        if (result.text) result.text = new Blob([result.text], { type: 'application/json;charset=utf-8' });
        self.postMessage(result);
      };
    }

    // 单文件插件不能依赖页面上的脚本路径。仅将插件自有的纯函数写入 Worker，文件和原库只经消息传送。
    function favoriteWorkerScript() {
      const constants = { MAX_FAVORITES, FAVORITE_FILE_LIMIT, FAVORITE_VALUE_FIELDS, B32, CONFLICT_IDENTITY };
      const helpers = [base32ToHex, normalizeHash, decodeMagnetPart, magnetXtParams, parseXtValue, resourceIdentity,
        groupIdentities, conflictKey, legacyFavoriteFields, legacyItemKey, itemKey, safeMagnet, safeHttp, isFavoriteRecord,
        favoriteFileTooLarge, parseFavoriteBackup, migrateFavoriteRow, favoriteKeys, toFavRecord,
        favoriteTransferResult, favoriteFileSteps, favoriteWorkerMain];
      return '"use strict";\nconst {' + Object.keys(constants).join(',') + '}=' + JSON.stringify(constants)
        + ';const blockedPairs=new WeakMap(), conflictKeys=new WeakMap();let conflictSerial=0;\n'
        + helpers.map(fn => fn.toString()).join('\n') + '\nfavoriteWorkerMain();';
    }

    function processFavoriteFile(job, input, done, failed, onFallback) {
      let worker, url, timer, closed = false;
      const release = () => {
        clearTimeout(timer);
        if (worker) { worker.terminate(); worker = null; }
        if (url) { URL.revokeObjectURL(url); url = null; }
      };
      job.stop = () => { closed = true; release(); };
      const finish = value => {
        if (closed) return;
        job.stop();
        done(value);
      };
      const fallback = () => {
        if (closed) return;
        release();
        const steps = favoriteFileSteps(input);
        const schedule = typeof window !== 'undefined' && typeof window.setTimeout === 'function';
        const advance = () => {
          if (closed) return;
          const start = Date.now();
          let step;
          try {
            do { step = steps.next(); } while (!step.done && (!schedule || Date.now() - start < 6));
          } catch {
            job.stop();
            return failed('无法处理文件');
          }
          if (step.done) finish(step.value);
          else timer = setTimeout(advance, 0);
        };
        if (!schedule) return advance();
        onFallback();
        timer = setTimeout(advance, 0);
      };
      if (typeof Worker !== 'function') return fallback();
      try {
        const script = new Blob([favoriteWorkerScript()], { type: 'application/javascript' });
        url = URL.createObjectURL(script);
        worker = new Worker(url);
        worker.onmessage = e => { if (worker) finish(e.data); };
        worker.onerror = e => { e.preventDefault(); if (worker) fallback(); };
        worker.onmessageerror = () => { if (worker) fallback(); };
        // 部分受限宿主只报告 CSP 错误而不回调。保留原始输入，以便无需重读即可降级。
        timer = setTimeout(fallback, 15000);
        worker.postMessage(input);
      } catch { fallback(); }
    }

    function downloadTextFile(filename, content) {
      try {
        const blob = content instanceof Blob ? content : new Blob([content], { type: 'text/plain;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(() => { try { URL.revokeObjectURL(url); } catch (e) {} }, 1000);
        return true;
      } catch (e) { return false; }
    }

    function mapAnimeGarden(rows) {
      // 阶段 94：直连接口的 resources 可能混入 null / 原始值（或调用方传入非数组）；
      // 逐条过滤只映射普通对象，避免 reading 'magnet' / .map is not a function 中断整源。
      return (Array.isArray(rows) ? rows : []).filter((r) => r && typeof r === 'object' && !Array.isArray(r)).map((r) => {
        const identity = resourceIdentity(r);
        const { magnet, hash } = identity;
        const provider = String(r.provider || '').trim().toLowerCase();
        // 阶段 35：发布者优先 fansub.name（去空白后非空），否则 publisher.name，否则空串；
        // 与 Host searchAnimeGarden / 桌面 src_animes / Android 一致。
        const fansubName = r.fansub && typeof r.fansub.name === 'string' ? r.fansub.name.trim() : '';
        const publisherName = r.publisher && typeof r.publisher.name === 'string' ? r.publisher.name.trim() : '';
        return checkedResource({
          id: 'animes:' + (r.id == null ? r.title : r.id),
          title: normalizeTitle(r.title),
          source: 'animes',
          provider,
          sources: ['animes'],
          providers: provider ? [provider] : [],
          type: r.type || '其他',
          size: typeof r.size === 'number' ? r.size : null,
          createdAt: r.createdAt || null,
          magnet,
          torrent: safeHttp(r.torrent),
          href: safeHttp(r.href),
          publisher: fansubName || publisherName || '',
          seeders: null,
          leechers: null,
          infoHash: hash,
          fileCount: null,
          format: null,
        }, identity);
      });
    }

    function formatForAiPrompt(query, items) {
      const top = (items || []).slice(0, 20);
      const lines = [
        '我在 BT 资源搜索插件里搜索了「' + query + '」，以下是筛选后的前 ' + top.length + ' 条候选结果：',
        '',
      ];
      top.forEach((r, i) => {
        const srcs = (r.sources && r.sources.length ? r.sources : [r.source || '未知'])
          .map((s) => SOURCE_LABEL[s] || s).join('+');
        const provs = (r.providers || []).filter((p) => p && (r.sources || []).indexOf(p) < 0)
          .map((p) => SOURCE_LABEL[p] || p).join('/');
        const tag = provs ? srcs + '/' + provs : srcs;
        const parts = [
          (i + 1) + '. [' + tag + '] ' + String(r.title || '').slice(0, 120),
          r.size != null ? fmtSize(r.size) : '大小未知',
        ];
        if (typeof r.seeders === 'number') parts.push('S:' + r.seeders + (typeof r.leechers === 'number' ? '/L:' + r.leechers : ''));
        if (r.createdAt) parts.push(fmtDate(r.createdAt));
        const { hash, conflict } = resourceIdentity(r);
        if (conflict) parts.push('资源标识冲突，已停用');
        if (hash) parts.push('hash:' + hash);
        // 每条候选附带磁力（含仅有 infoHash 自动补全的结果），AI 不必自行拼接。
        const mag = magnetForItem(r);
        if (mag) parts.push(mag);
        lines.push(parts.join(' | '));
      });
      lines.push('');
      if (top.some(row => resourceIdentity(row).conflict)) {
        lines.push('请跳过资源标识冲突的条目，仅比较有可用磁力链接的候选，不要推测或补全冲突链接。');
      } else lines.push('请帮我对比以上候选版本的画质/编码（如 REMUX/BDRip/WebRip/HEVC）、字幕组口碑、合集完整度与做种健康度，推荐最值得下载的 1~2 个序号，并直接给出对应磁力链接（magnet:?xt=urn:btih:<hash>）。');
      return lines.join('\n');
    }

    // 当前筛选结果的来源标签：与「复制给 AI」同一规则（sources + 额外透传的 providers）。
    function resultSourceTag(r) {
      const sources = Array.isArray(r && r.sources) ? r.sources : [];
      const srcs = (sources.length ? sources : [((r && r.source) || '未知')])
        .map((s) => SOURCE_LABEL[s] || s).join('+');
      const provs = (Array.isArray(r && r.providers) ? r.providers : []).filter((p) => p && sources.indexOf(p) < 0)
        .map((p) => SOURCE_LABEL[p] || p).join('/');
      return provs ? srcs + '/' + provs : srcs;
    }

    // 导出时间戳（本地时间）：文件名用 YYYYMMDD-HHMM，正文首部用 YYYY-MM-DD HH:mm:ss。
    function exportFileStamp(d) {
      const x = d || new Date();
      return '' + x.getFullYear() + pad(x.getMonth() + 1) + pad(x.getDate())
        + '-' + pad(x.getHours()) + pad(x.getMinutes());
    }
    function exportDisplayTime(d) {
      const x = d || new Date();
      return x.getFullYear() + '-' + pad(x.getMonth() + 1) + '-' + pad(x.getDate())
        + ' ' + pad(x.getHours()) + ':' + pad(x.getMinutes()) + ':' + pad(x.getSeconds());
    }

    // 导出标题单行清洗（与桌面 exportTxtSafe 的单行口径一致）：换行 / 制表符 / 行分隔符折叠为
    // 一个空格，去掉其余 C0 控制字符（U+0000–U+001F）与 DEL（U+007F），保留正常 Unicode、
    // 普通空格与前后空白（不 trim、不折叠普通空格，正常标题原样输出）。
    function exportTitleText(value) {
      return String(value == null ? '' : value)
        .replace(/[\r\n\t\u2028\u2029]+/g, ' ')
        .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]+/g, '');
    }

    // 把当前筛选 / 排序后的结果池格式化为纯文本（数组 join 一次拼接）。
    // 纯函数：不发网络请求、不写本地存储、不改写条目；磁力只经 magnetForItem + enrichMagnet，
    // 无合法磁力时输出占位文案，不拼接任何假链接。source === 'clm' 时如实注明只导出已加载窗口。
    // opts.loading 为 true 表示仍在流式接收来源：首部注明「仍在加载 / 非最终完整结果」，
    // 仍只导出调用方传入的当前筛选快照，不伪造未到达结果；默认（非加载）输出与旧版一致。
    function formatResultsForExport(items, opts) {
      const o = opts || {};
      const list = Array.isArray(items) ? items : [];
      const at = o.exportedAt || new Date();
      const srcKey = o.source || 'all';
      const loading = !!o.loading;
      const sortKey = o.sort || 'date';
      const sortOpt = SORT_OPTIONS.find((x) => x[0] === sortKey);
      const srcOpt = SOURCES.find((x) => x[0] === srcKey);
      const lines = [
        'BT 搜索结果导出',
        '导出时间：' + exportDisplayTime(at),
        '结果条数：' + list.length,
      ];
      if (o.query) lines.push('关键词：' + String(o.query));
      lines.push('排序：' + (sortOpt ? sortOpt[1] : String(sortKey)) + (o.sortOrder === 'asc' ? ' ↑' : ' ↓'));
      lines.push('来源：' + (srcOpt ? srcOpt[1] : String(srcKey)));
      if (srcKey === 'clm') {
        lines.push('范围：磁力猫单源仅导出当前已加载的筛选结果（' + list.length + ' 条）；站点其余分页尚未加载，不在本次导出中。');
      } else if (srcKey === 'all' && o.includesClm === true) {
        // 「全部」模式只并入磁力猫按当前站点排序（时间 / 大小）的前 120 条；范围说明如实披露上限。
        lines.push('范围：磁力猫仅并入前 ' + CLM_ALL_LIMIT + ' 条（按当前'
          + (sortKey === 'size' ? '大小' : '时间') + '排序），站点其余分页未加载。');
      }
      if (loading) {
        lines.push('范围：当前仍在加载，已收到 ' + list.length + ' 条（筛选后），非最终完整结果；'
          + (srcKey === 'clm'
            ? '导出的是此刻已加载的当前页窗口，加载完成后可能更多。'
            : '导出的是此刻已到达、不受每页条数 / 翻页限制的筛选与排序结果，其余来源到达后可能更多。'));
      } else if (srcKey !== 'clm') {
        lines.push('范围：当前筛选与排序后的全部结果（不受每页条数 / 翻页限制）。');
      }
      if (!list.length) {
        lines.push('', '（当前没有可导出的结果）');
        return lines.join('\n');
      }
      list.forEach((raw, i) => {
        const row = raw || {};
        const peers = cleanPeerFields(row);
        const mag = enrichMagnet(magnetForItem(row), !!o.appendTrackers);
        const peerParts = [];
        if (typeof peers.seeders === 'number') peerParts.push('做种：' + peers.seeders);
        if (typeof peers.leechers === 'number') peerParts.push('下载：' + peers.leechers);
        lines.push('');
        lines.push((i + 1) + '. ' + exportTitleText(row.title));
        lines.push('   来源：' + resultSourceTag(row)
          + ' | 类型：' + String(row.type || '其他')
          + ' | 大小：' + fmtSize(row.size)
          + ' | 日期：' + fmtDate(row.createdAt));
        if (peerParts.length) lines.push('   ' + peerParts.join(' | '));
        lines.push('   磁力：' + (mag || (resourceIdentity(row).conflict ? '（资源标识冲突）' : '（无可用磁力链接）')));
      });
      return lines.join('\n');
    }

    function seederBadge(r) {
      // 只读归一：旧收藏可能残留溢出/负值，显示时复用搜索结果的清洗规则，
      // 异常值按未知处理（不显示超大做种数），不改写收藏存储。
      r = cleanPeerFields(r);
      if (typeof r.seeders !== 'number' || !isFinite(r.seeders)) return null;
      // 做种徽标保持彩色语义，但小字用高对比的 *Text token（浅色压暗 / 深色提亮），底色仍是浅色 tint。
      const color = r.seeders >= 20 ? C.okText : (r.seeders > 0 ? C.warnText : C.errText);
      const tintHex = r.seeders >= 20 ? '#16a34a' : (r.seeders > 0 ? '#d97706' : '#dc2626');
      const label = '↑' + r.seeders + (typeof r.leechers === 'number' ? ' ↓' + r.leechers : '');
      return h('span', {
        title: '做种数 ' + r.seeders + (typeof r.leechers === 'number' ? ' / 下载数 ' + r.leechers : ''),
        style: {
          display: 'inline-block', padding: '1px 6px', borderRadius: 6, fontSize: 11,
          lineHeight: '17px', fontWeight: 600, color, background: tint(tintHex, 0.13),
          whiteSpace: 'nowrap',
        },
      }, label);
    }

    function sourceBadges(r) {
      const srcs = Array.isArray(r.sources) && r.sources.length ? r.sources : [r.source || 'unknown'];
      const provs = Array.isArray(r.providers) ? r.providers : (r.provider ? [r.provider] : []);
      const nodes = [];
      srcs.forEach((s, idx) => {
        const col = sourceTone(s);
        let text = SOURCE_LABEL[s] || s;
        if (s === 'animes' && provs.length) {
          const sub = provs.map((p) => SOURCE_LABEL[p] || p).filter((lbl) => lbl !== text);
          if (sub.length) text = text + '·' + sub.join('/');
        }
        nodes.push(h('span', {
          key: 'src-' + s + '-' + idx,
          style: { display: 'inline-flex', alignItems: 'center', gap: 4, fontSize: 11.5, color: toneText(col), fontWeight: 500, whiteSpace: 'nowrap' },
        },
          h('span', { style: { width: 6, height: 6, borderRadius: 3, background: col, display: 'inline-block' } }),
          h('span', { style: { minWidth: 0, whiteSpace: 'normal', overflowWrap: 'anywhere' } }, text)
        ));
      });
      return nodes;
    }

    // ------------------------------------------------------------------
    // 主面板组件
    // ------------------------------------------------------------------
    function SavedFilterPicker({ current, remotePage, apply, notify }) {
      const [open, setOpen] = useState(false);
      const [saved, setSaved] = useState(readSavedFilters);
      const [confirmId, setConfirmId] = useState('');
      const triggerRef = useRef(null);
      const panelRef = useRef(null);
      const pendingFocus = useRef(null);
      const value = savedFilterValue(current);
      const sameFilter = item => value && savedFilterKey(value) === savedFilterKey(item);
      const duplicate = saved.items.some(sameFilter);
      const full = saved.items.length >= SAVED_FILTER_LIMIT;
      const tooLong = current.filterText.trim().length > SAVED_FILTER_TEXT_LIMIT;
      const hint = tooLong ? '筛选词最多可保存 ' + SAVED_FILTER_TEXT_LIMIT + ' 个字符。'
        : !value ? '先添加筛选词、快捷标签、文件类型、体积或时间条件。'
        : duplicate ? '当前组合已保存。'
        : full ? '已存满，请先删除一组常用筛选。'
        : savedFilterLabel(value);
      useLayoutEffect(() => {
        const selector = pendingFocus.current;
        if (!selector) return;
        pendingFocus.current = null;
        const next = panelRef.current?.querySelector(selector) || triggerRef.current;
        focusElementIfUsable(next);
        next?.scrollIntoView?.({block:'nearest', inline:'nearest'});
      });
      useEffect(() => {
        if (!open) return;
        const refresh = event => {
          if (event.key !== null && event.key !== SAVED_FILTER_KEY) return;
          if (panelRef.current?.contains(document.activeElement)) pendingFocus.current = '.bt-p-preset-save:not(:disabled)';
          setSaved(readSavedFilters());
          setConfirmId('');
        };
        window.addEventListener('storage', refresh);
        return () => window.removeEventListener('storage', refresh);
      }, [open]);
      const toggle = () => {
        if (!open) setSaved(readSavedFilters());
        setConfirmId('');
        setOpen(!open);
      };
      const cancelDelete = () => {
        pendingFocus.current = '[data-remove-preset="' + confirmId + '"]';
        setConfirmId('');
      };
      const onKeyDown = e => {
        if (!open || e.key !== 'Escape' || isImeComposing(e)) return;
        e.preventDefault();
        e.stopPropagation();
        if (confirmId) cancelDelete();
        else { toggle(); focusElementIfUsable(triggerRef.current); }
      };
      // 另一个窗口可能已保存或删除。同一组合重新保存会获得新的 id，旧确认不能删掉新记录。
      const fresh = item => {
        const latest = readSavedFilters();
        setSaved(latest);
        if (latest.error || (item && !latest.items.some(other => other.id === item.id &&
            savedFilterKey(other) === savedFilterKey(item)))) {
          setConfirmId('');
          pendingFocus.current = '.bt-p-preset-save:not(:disabled)';
          notify(latest.error || '常用筛选已在其他窗口更改，请重新选择', 'warn');
          return null;
        }
        return latest.items;
      };
      const commit = (items, removing) => {
        if (!saveJson(SAVED_FILTER_KEY, items)) {
          notify(removing ? '删除失败，原记录已保留' : '常用筛选未保存，请检查本机存储空间或权限', 'error');
          return;
        }
        pendingFocus.current = removing ? '.bt-p-preset-apply' : '.bt-p-preset-trigger';
        setSaved({ items });
        setConfirmId('');
        notify(removing ? '已删除常用筛选' : '已保存到本机常用筛选');
      };
      const save = () => {
        const items = fresh();
        if (!items || !value) return;
        if (items.some(sameFilter) || items.length >= SAVED_FILTER_LIMIT) {
          focusElementIfUsable(triggerRef.current);
          notify(items.some(sameFilter) ? '当前组合已保存' : '已存满，请先删除一组常用筛选', 'warn');
          return;
        }
        const id = Date.now().toString(36) + '-' + Math.random().toString(36).slice(2);
        commit([{ id, ...value }, ...items], false);
      };
      const remove = item => {
        const items = fresh(item);
        if (items) commit(items.filter(other => other.id !== item.id), true);
      };
      const usePreset = item => {
        if (!fresh(item)) return;
        apply(item);
        toggle();
        notify(remotePage ? '已应用常用筛选，仅筛选当前页' : '已应用常用筛选');
        pendingFocus.current = '.bt-p-preset-trigger';
      };
      return h(React.Fragment, null,
        h('button', {
          type: 'button', ref: triggerRef, className: 'bt-p-preset-trigger bt-p-btn',
          'aria-label': '常用筛选', 'aria-expanded': open,
          title: '保存或套用常用筛选组合', onClick: toggle, onKeyDown,
        },
          h('svg', { width: 14, height: 14, viewBox: '0 0 24 24', 'aria-hidden': true, fill: duplicate ? 'currentColor' : 'none',
            stroke: 'currentColor', strokeWidth: 1.9, strokeLinejoin: 'round' },
            h('path', { d:'M6 3h12q1 0 1 1v17l-7-4.5L5 21V4q0-1 1-1Z' })),
          '常用筛选', h('span', {'aria-hidden':true},open ? '▴' : '▾')
        ),
        open && h('section', {
          ref: panelRef, className:'bt-p-presets', 'aria-label':'本机常用筛选', onKeyDown,
        },
          saved.error
            ? h('div', {role:'alert'},saved.error, h('button', {
                type:'button', onClick: () => { setSaved(readSavedFilters()); focusElementIfUsable(triggerRef.current); },
              }, '重新读取'))
            : h(React.Fragment, null,
              h('div', {className:'bt-p-preset-head'},
                h('strong', {}, '本机常用筛选 ' + saved.items.length + '/' + SAVED_FILTER_LIMIT),
                h('button', { type:'button', className:'bt-p-preset-save', onClick:save, disabled:!value || full || duplicate },
                  '保存当前筛选')
              ),
              h('div', {className:'bt-p-preset-hint'}, hint),
              remotePage && h('div', {className:'bt-p-preset-hint'},'磁力猫仅筛选当前页'),
              saved.items.length > 0 && h('ul', {}, saved.items.map(item => {
                const label = savedFilterLabel(item);
                return h('li', {key:item.id},
                  confirmId === item.id
                    ? h(React.Fragment, null,
                      h('span', {role:'status'}, '删除这组筛选？ ', label),
                      h('button', {type:'button', className:'bt-p-preset-cancel', onClick:cancelDelete},'取消'),
                      h('button', {type:'button', className:'bt-p-preset-danger', onClick:() => remove(item)},'确认删除'))
                    : h(React.Fragment, null,
                      h('button', {
                        type:'button', className:'bt-p-preset-apply', title:label, 'aria-label':'应用筛选：' + label,
                        'aria-current':sameFilter(item) ? 'true' : undefined, onClick:() => usePreset(item),
                      }, sameFilter(item) && h('span',{'aria-hidden':true},'✓ '), label),
                      h('button', {
                        type:'button', 'data-remove-preset':item.id, 'aria-label':'删除筛选：' + label,
                        onClick:() => { pendingFocus.current = '.bt-p-preset-cancel'; setConfirmId(item.id); },
                      }, '删除'))
                );
              }))
            )
        )
      );
    }

    // 滑动时只重绘调色器，用面板变量预览，避免重建后面的结果列表。
    function AccentEditor({ current, active, preview, commit, notify, focusAfterCommit }) {
      const [expanded, setExpanded] = useState(false);
      const [draft,setDraft] = useState(() => ({ text:current, hsv:accentHsv(current) }));
      const draftRef = useRef(draft);
      const [colors,setColors] = useState(readSavedAccents);
      const saveButton = useRef(null);
      const hex = normalizeAccent(draft.text);
      const included = !!colors?.includes(hex);
      const limit = colors && colors.length >= SAVED_ACCENT_LIMIT;
      const setPicker = next => { draftRef.current = next; setDraft(next); };
      const apply = color => {
        if (!color) return;
        setPicker({text:color, hsv:accentHsv(color)});
        commit(color);
      };
      const edit = e => {
        const text = e.target.value, color = normalizeAccent(text);
        if (color) apply(color);
        else setPicker({ ...draftRef.current, text });
      };
      const slide = (index, event) => {
        const value = Number(event.currentTarget.value);
        const hsv = draftRef.current.hsv.slice();
        if (!Number.isFinite(value) || value === hsv[index]) return;
        hsv[index] = Math.max(0, Math.min(index ? 100 : 360, Math.round(value)));
        const text = hsvAccent(hsv);
        setPicker({text,hsv});
        preview(text);
      };
      const save = (color,remove) => {
        if (!color) return;
        const previous = readSavedAccents();
        if (!previous) {
          setColors(null);
          return notify('无法读取收藏的主题色，未覆盖原有内容','error');
        }
        if (previous.includes(color) !== remove) {
          setColors(previous);
          return notify(remove ? '此主题色已移除' : '此主题色已收藏');
        }
        if (!remove && previous.length>=SAVED_ACCENT_LIMIT) {
          setColors(previous);
          return notify('最多收藏 24 个主题色，请先移除一个','warn');
        }
        const next = remove ? previous.filter(item => item!==color) : [color,...previous];
        if (!saveJson(SAVED_ACCENTS_KEY,next)) return notify('主题色收藏未保存，请检查本地存储','error');
        setColors(next);
        if (remove) focusAfterCommit([() => saveButton.current]);
        notify(remove ? '已移除主题色 '+color : '已收藏主题色 '+color);
      };
      const swatch = color => h('span', {
        className:'bt-p-swatch', 'aria-hidden':true, style:{ backgroundColor:color },
      });
      const tracks = [
        'linear-gradient(to right,#f00,#ff0,#0f0,#0ff,#00f,#f0f,#f00)',
        'linear-gradient(to right,' + hsvAccent([0,0,draft.hsv[2]]) + ',' + hsvAccent([draft.hsv[0],100,draft.hsv[2]]) + ')',
        'linear-gradient(to right,#000,' + hsvAccent([draft.hsv[0],draft.hsv[1],100]) + ')',
      ];
      const finish = () => commit();
      return h('div', { className:'bt-p-look-card bt-p-layout bt-p-color-card' },
        h('button', { type:'button', id:'bt-color-trigger', 'aria-controls':'bt-color-panel',
          'aria-expanded':expanded, 'aria-describedby':'bt-color-summary',
          onClick:() => { finish(); if (!expanded) setColors(readSavedAccents()); setExpanded(!expanded); },
        }, '自定义主题色'),
        h('span', { id:'bt-color-summary', className:'bt-p-look-description' }, swatch(hex || current),
          (active ? '已应用 ' : '自定义 ') + (hex || current) + (colors?.length ? ' · 收藏 '+colors.length+' 色' : '')),
        expanded && h('div', { id:'bt-color-panel' },
          h('div', { className:'bt-p-color-value' },
            h('input', {
              type:'text', spellCheck:false, autoComplete:'off', 'aria-label':'主题色值', placeholder:'#RRGGBB',
              'aria-invalid':hex ? undefined : 'true', 'aria-describedby':hex ? undefined : 'bt-color-error',
              value:draft.text, maxLength:7, onChange:edit,
              onKeyDown:e => { if(e.key==='Enter' && !isImeComposing(e)){e.preventDefault();apply(hex);} },
            }),
            h('button', { type:'button', disabled:!hex, onClick:() => apply(hex), className:'bt-p-color-apply',
              style:{ background:hex || current, color:pickedAccentStyle(hex || current)['--bt-picked-on'] },
            }, '应用此色')
          ),
          !hex && h('div', { id:'bt-color-error', role:'alert', style:{color:C.errText,fontSize:12} }, '请输入六位色值，如 #7C3AED'),
          ['色相','饱和度','明度'].map((name,index) => {
            const shown = draft.hsv[index] + (index ? '%' : '°');
            return h('label', { key:name, className:'bt-p-color-channel' },
              h('span', null, name), h('span', { 'aria-hidden':true }, shown),
              h('input', {
                type:'range', min:0, max:index ? 100 : 360, step:1, value:draft.hsv[index],
                'aria-label':name, 'aria-valuetext':shown, style:{'--bt-track':tracks[index]},
                onPointerDown:e => { try { e.currentTarget.setPointerCapture(e.pointerId); } catch {} },
                onInput:e => slide(index,e),
                onChange:e => { slide(index,e); if(e.nativeEvent?.type==='change')finish(); },
                onPointerUp:finish, onLostPointerCapture:finish, onPointerCancel:finish, onBlur:finish, onKeyUp:finish,
              })
            );
          }),
          h('div', { className:'bt-p-color-actions' },
            h('strong', null, '收藏色 ' + (colors?.length || 0) + '/' + SAVED_ACCENT_LIMIT),
            h('button', { ref:saveButton,type:'button','aria-disabled':!hex || included || limit || !colors ? 'true' : undefined,
              onClick:() => save(hex,false) }, '收藏当前色')
          ),
          !colors ? h('span',{role:'alert',style:{color:C.errText}},'无法读取收藏的主题色，已保留原件') :
            (limit || included) && h('span',{className:'bt-p-look-description'}, limit ? '最多收藏 24 个主题色，可先移除一个' : '当前色已收藏'),
          colors?.length > 0 && h('div', { className:'bt-p-color-list' },
            colors.map(color => h('div', { key:color },
              h('button', { type:'button', 'aria-label':'应用收藏色 '+color, 'aria-pressed':active && color===hex,
                onClick:() => apply(color) }, swatch(color), color),
              h('button', { type:'button', 'aria-label':'移除收藏色 '+color, title:'移除 '+color, onClick:() => save(color,true) }, '×')
            )))
        )
      );
    }

    function BtSearchPanel() {
      const [appearanceOpen, setAppearanceOpen] = useState(false);
      const [resetAppearance, setResetAppearance] = useState(false);
      const [glassEnabled, setGlassEnabled] = useState(() => loadStr(GLASS_ON, '1') !== '0');
      const [panelGradient, setPanelGradient] = useState(() => loadStr(PANEL_GRADIENT, '1') !== '0');
      const [customColor, setCustomColor] = useState(() => normalizeAccent(loadStr(CUSTOM_ACCENT_KEY,'')) || SAMPLE_ACCENT);
      const pendingAccent = useRef('');
      const [accent, setAccent] = useState(() => {
        const saved = loadStr(ACCENT_KEY, 'default');
        return saved === 'custom' || ACCENTS.some(([id]) => saved === id) ? saved : 'default';
      });
      // 每个插件实例只给自己的面板设置色值，保留宿主默认和独立的状态色。
      const palette = ACCENTS.find(([id]) => id === accent) || ACCENTS[0];
      const C = accent === 'default' ? HOST_COLORS : accent === 'custom' ? PICKED_COLORS : CUSTOM_COLORS;
      const brandFill = accent === 'custom' ? 'var(--bt-accent)' : C.brand;
      const customStyle = useMemo(() => pickedAccentStyle(customColor), [customColor]);
      const appearanceButtonRef = useRef(null);
      const glassSwitchRef = useRef(null);
      const appearanceResetRef = useRef(null);
      const appearanceCancelRef = useRef(null);
      const presetGroupRef = useRef(null);
      const [query, setDraft] = useState('');
      const [activeQuery, setActiveQuery] = useState('');
      const [error, setError] = useState('');
      const [hasSearched, setHasSearched] = useState(false);
      const [tab, setTab] = useState('search');

      // 搜索参数（变化触发网络请求）
      const [source, setSource] = useState('all');
      const [mode, setMode] = useState('broad');
      const [network, setNetwork] = useState(loadNetworkSettings);
      const networkRef = useRef(network);
      const { enabled: enabledSources, mirrors: clmMirrors } = network;
      const [sourceDraft, setSourceDraft] = useState(() => enabledSources);

      // 视图参数（纯本地计算，零网络请求；仅磁力猫单源排序/翻页发窗口请求）
      const [type, setType] = useState('all');
      const [browseOpen, setBrowseOpen] = useState(false);
      const [autoHideBars, setAutoHideBars] = useState(() => loadStr(AUTO_HIDE_BARS, '0') === '1');
      const [barsHidden, setBarsHidden] = useState(false);
      const readingTopRef = useRef(0);
      const [defaultCollapse, setDefaultCollapse] = useState(loadDefaultCollapse);
      const [defaultSearchSort, setDefaultSearchSort] = useState(() => readSearchSort(loadStr(DEFAULT_SEARCH_SORT, '')));
      const [sort, setSort] = useState(() => defaultSearchSort || loadDefaultSort());
      const [sortOrder, setSortOrder] = useState(loadSortOrder);
      const [pageSize, setPageSize] = useState(loadPageSize);
      const [curPage, setCurPage] = useState(1);
      const [filterText, setFilterText] = useState('');
      const [quickFilters, setQuickFilters] = useState([]);
      const [sizeRange, setSizeRange] = useState('all');
      const [timeRange, setTimeRange] = useState('all');
      const [fileType, setFileType] = useState('all');
      const [viewMode, setViewMode] = useState(loadViewMode);
      const [pageLayouts, setPageLayouts] = useState(loadPageLayouts);
      const [layoutOpen, setLayoutOpen] = useState(false);
      const [fittingColumns, setFittingColumns] = useState(1);
      const gridMeasureRef = useRef(null);
      const [filtersOpen, setFiltersOpen] = useState(() => defaultCollapse === null ? loadFiltersOpen() : !defaultCollapse);
      const collapseOnSearch = defaultCollapse ?? !filtersOpen;
      const sortOnSearch = defaultSearchSort || sort;
      const [grabbedList, setGrabbedList] = useState(loadGrabbedList);
      const [appendTrackers, setAppendTrackers] = useState(loadAppendTrackers);

      // 搜索池跟随面板实例。同一面板切换标签可复用，卸载后不把旧卡和 loading 带给新面板。
      const poolRef = useRef(null);
      if (!poolRef.current) {
        poolRef.current = {
          rawKey: '', bySource: {}, arrivalOrder: [], retryOrder: null,
          clmPageKey: '', clmPageRows: [], clmTotal: null, clmMaxPage: null,
          fallbackNote: '',
        };
      }
      const poolState = poolRef.current;
      // 异步池刷新刻度 & 交互反馈
      const [poolTick, setPoolTick] = useState(0);
      const [clmLoading, setClmLoading] = useState(false);
      const [copiedKey, setCopiedKey] = useState('');
      const [selectedKeys, setSelectedKeys] = useState(() => new Set());
      const [toast, setToast] = useState('');
      const [toastTone, setToastTone] = useState('ok');
      const [showBackTop, setShowBackTop] = useState(false);
      // 来源状态徽标默认收起（只显示摘要 + 异常源），按需展开查看全部源。
      const [statusExpanded, setStatusExpanded] = useState(false);

      // 收藏与历史
      const [historyState, setHistoryState] = useState(readHistory);
      const history = historyState.items;
      const [clearPrompt, setClearPrompt] = useState(null);
      const historyClearRef = useRef(null);
      const historyCancelRef = useRef(null);
      const historyReloadRef = useRef(null);
      const pendingClearRef = useRef(null);
      const [favoritesState, setFavoritesState] = useState(loadFavoritesState);
      const [pendingFavorite, setPendingFavorite] = useState(null);
      const pendingFavoriteRef = useRef(null);
      const retryFavoriteRef = useRef(null);
      const favoritesBlocked = !!favoritesState.issue;
      const favorites = favoritesState.items;
      const [tagState, setTagState] = useState(readFavoriteTags);
      const favoriteTags = tagState.items;
      const [favFilter, setFavFilter] = useState('');
      // 收藏排序方式（持久化到 bt-fav-sort；默认 recent 保持「最近收藏在前」的原有顺序）。
      const [favSort, setFavSort] = useState(loadFavSort);
      // 收藏列表当前允许渲染的条数上限（不持久化；切换筛选 / 排序 / 视图 / Tab 或批量变更后回到初始批次）。
      const [favVisibleLimit, setFavVisibleLimit] = useState(FAV_PAGE_SIZE);
      const [confirmClearFav, showClearFav] = useState(false);
      const confirmFavRef = useRef(null);
      const clearFavButtonRef = useRef(null);
      const clearFavCancelRef = useRef(null);
      const setConfirmClearFav = value => {
        confirmFavRef.current = value;
        showClearFav(value);
      };

      // 源设置弹层 & 健康检查
      const [settingsOpen, setSettingsOpen] = useState(false);
      const [frostEnabled, setFrostEnabled] = useState(() => loadStr(FROST_ON, '1') !== '0');
      const frostRef = useRef(null);
      if (!frostRef.current) frostRef.current = { strength: loadFrostStrength(), dirty: false };
      const frostLabelRef = useRef(null);
      const frostRangeRef = useRef(null);
      const [mirrorDraft, setMirrorDraft] = useState(() => clmMirrors || '');
      const [mirrorTouched, setMirrorTouched] = useState(false);
      const [healthReport, setHealthReport] = useState(null);
      const [healthLoading, setHealthLoading] = useState(false);
      const [healthFailedOnly, setHealthFailedOnly] = useState(false);
      const revealHealthRef = useRef(false);

      const reqSeq = useRef(0);
      const sourceCtrls = useRef({});
      const runCtrlRef = useRef(null);
      // 健康检测请求的 controller / 请求序号 / 定时器：用于超时、连续触发与关闭弹层时中止旧请求。
      const healthCtrlRef = useRef(null);
      const healthSeqRef = useRef(0);
      const healthTimerRef = useRef(null);
      const selectedRecordsRef = useRef(new Map());
      const containerRef = useRef(null);
      // 阶段72：卡片指针跟随高光当前激活的 DOM 节点（事件委托在根容器上，仅写 paint-only CSS 变量/属性）。
      const cardGlareRef = useRef(null);
      // 阶段73：高光合帧——每次 pointermove 只记录最新坐标并请求动画帧，每帧最多一次 rect 读取与变量写入。
      const cardGlareRafRef = useRef(0);
      const cardGlarePendingRef = useRef(null);
      // 结果区容器（tabIndex=-1）：点击 / 键盘应用流式更新后接住焦点，避免胶囊卸载后焦点掉到 body。
      const resultsRef = useRef(null);
      // Tab 按钮 ref，用于 tablist 方向键切换后移动焦点。
      const tabRefs = useRef({});
      const dockRef = useRef(null);
      const shaftRef = useRef(null);
      // 收藏 tabpanel（tabIndex=-1）：最后一批「显示更多」按钮卸载时接住焦点。
      const favoritesPanelRef = useRef(null);
      // streamInfoRef 暴露最新池的页数给滚动/点击回调（回调里不读可能过期的闭包 state）。
      const streamFreezeRef = useRef(null);
      const streamInfoRef = useRef({ totalPages: 1 });
      const searchInputRef = useRef(null);
      const copyTimerRef = useRef(null);
      const toastTimerRef = useRef(null);
      const favImportInputRef = useRef(null);
      const [importPreview, setImportPreview] = useState(null);
      const importPreviewRef = useRef(null);
      const importButtonRef = useRef(null);
      const importCancelRef = useRef(null);
      const dropImportPreview = () => {
        importPreviewRef.current = null;
        setImportPreview(null);
      };
      const [fileView, setFileView] = useState(null);
      const fileJobRef = useRef(null);
      const fileActionRef = useRef(null);
      const backupButtonRef = useRef(null);
      const invalidatedImportRef = useRef(false);
      const fileJobLive = job => fileJobRef.current === job && job.epoch === favReadEpoch.current;
      const endFavoriteFile = (unmount = false) => {
        const job = fileJobRef.current;
        if (!job) return;
        fileJobRef.current = null; // 先解除所有回调的写权限，再通知浏览器中止。
        job.stop?.();
        try { job.reader?.abort?.(); } catch { /* 宿主可能已经停止读取 */ }
        if (!unmount) setFileView(null);
      };
      const favPickerRef = useRef(null);
      const favoritesRef = useRef(favoritesState);
      const favReloadRef = useRef(null);
      const favReadEpoch = useRef(0);
      // 操作后焦点恢复（写前捕获 → 提交后尝试）：
      //   • pendingFocusRef 保存本次操作提交后要依次尝试的候选（元素或返回 ref 的函数）；
      //   • 行/卡片级引用用于触发控件本身被卸载时，把焦点交给相邻行的同类控件；
      //   • filterInputRef / settingsButtonRef 是没有筛选可清、设置面板关闭后的稳定落点。
      const pendingFocusRef = useRef(null);
      const filterInputRef = useRef(null);
      const settingsButtonRef = useRef(null);
      const historyDeleteRefs = useRef(new Map());
      const favStarRefs = useRef(new Map());
      // 阶段39：面板稳定性所需的稳定焦点落点与计时器。
      //   • statusPanelRef：来源状态摘要区（tabIndex=-1），失败源「重试 / 重试全部失败」按钮卸载后的落点；
      //   • settingsPanelRef：源设置弹层（tabIndex=-1），「清空已取用记录」变禁用后的落点；
      //   • favTagRemoveRefs：收藏标签移除按钮（主页 + 历史页），标签被移除后落到相邻标签；
      //   • roundTimerRef / roundActiveRef / roundKeyRef：整轮总截止与「同指纹在途去重」；
      //   • submitTimerRef：Enter 提交防抖计时器；
      //   • suppressFreezeRef：重试进行中不进入流式冻结（避免重试结果被冻结成只显示前几张卡）。
      const statusPanelRef = useRef(null);
      const settingsPanelRef = useRef(null);
      const favTagRemoveRefs = useRef(new Map());
      const roundTimerRef = useRef(null);
      const submitTimerRef = useRef(null);
      const roundActiveRef = useRef(false);
      const roundKeyRef = useRef('');
      const suppressFreezeRef = useRef(false);

      const showToast = (msg, tone = 'ok') => {
        setToast(msg);
        setToastTone(tone);
        if (toastTimerRef.current) clearTimeout(toastTimerRef.current);
        toastTimerRef.current = setTimeout(() => setToast(''), 2000);
      };
      // 记录一组焦点候选（按优先级排序）；真正移动焦点的时机在提交后的 effect 里。
      const focusAfterCommit = (candidates) => {
        pendingFocusRef.current = candidates || [];
      };

      // 切换 Tab 时把收藏列表恢复到初始批次：离开后再返回收藏页不会保留「已展开到全部」的状态。
      // 底栏始终可用，切换时滚动容器归零，新视图从顶部开始展示。
      const dismissClearHistory = () => {
        pendingClearRef.current = null;
        setClearPrompt(null);
      };
      const switchTab = (next) => {
        setBarsHidden(false);
        const scroller = containerRef.current;
        if (scroller && scroller.scrollTop > 0) {
          try { scroller.scrollTop = 0; } catch (e) { /* 忽略 */ }
          setShowBackTop(false);
        }
        if (tab === 'favorites' && next !== tab) {
          favReadEpoch.current += 1;
          endFavoriteFile();
          dropImportPreview();
        }
        setConfirmClearFav(false);
        setFavVisibleLimit(FAV_PAGE_SIZE);
        if (next === 'history') setHistoryState(readHistory());
        dismissClearHistory();
        setTab(next);
      };

      // 宿主可能只调整侧栏宽度或字号，窗口尺寸并不变。用实际内容宽度和 em/rem 尺寸
      // 计算容纳列数，避免把垂直滚动条算入可用空间。自动降列永不改写用户偏好。
      useLayoutEffect(() => {
        const root = containerRef.current;
        const probe = gridMeasureRef.current;
        const win = root?.ownerDocument?.defaultView;
        if (!win?.getComputedStyle || !probe) return;
        const measure = () => {
          const css = win.getComputedStyle(root);
          const width = root.clientWidth - parseFloat(css.paddingLeft) - parseFloat(css.paddingRight);
          const minimum = probe.offsetWidth;
          if (!(width > 0 && minimum > 0)) return;
          const cells = Math.floor((width + ITEM_GAP) / (minimum + ITEM_GAP));
          setFittingColumns(Math.max(1, Math.min(5, cells)));
        };
        measure();
        const observer = win.ResizeObserver && new win.ResizeObserver(measure);
        observer?.observe(root);
        observer?.observe(probe);
        win.addEventListener('resize', measure);
        return () => {
          observer?.disconnect();
          win.removeEventListener('resize', measure);
        };
      }, []);

      // 读宿主实际 layer-1 颜色，适配 DSH 单独设定的主题及运行中切换。
      // dock 的父节点用 color 解析变量，避免把 rgb/hex 等指定方式写死。
      useLayoutEffect(() => {
        const dock = dockRef.current;
        const slot = dock?.parentElement;
        const win = dock?.ownerDocument?.defaultView;
        if (!slot || !win || typeof win.getComputedStyle !== 'function') return;
        const syncTheme = () => {
          const channels = win.getComputedStyle(slot).color.match(/[\d.]+/g);
          if (!channels || channels.length < 3) return;
          const [r, g, b] = channels.map(Number);
          const dark = String((r * 0.2126 + g * 0.7152 + b * 0.0722) < 128);
          if (dock.dataset.shaftDark !== dark) dock.dataset.shaftDark = dark;
          if (containerRef.current) containerRef.current.dataset.btDark = dark;
        };
        syncTheme();
        const theme = win.MutationObserver && new win.MutationObserver(syncTheme);
        if (theme) {
          for (let parent = containerRef.current; parent; parent = parent.parentElement) {
            theme.observe(parent, { attributes: true, attributeFilter: ['class', 'style', 'data-theme', 'data-color-mode', 'data-ds-dark-theme', 'data-ds-theme-source'] });
          }
        }
        const darkQuery = win.matchMedia?.('(prefers-color-scheme: dark)');
        darkQuery?.addEventListener?.('change', syncTheme);
        const shaft = mountShaftDock(dock, (index) => tabRefs.current[TAB_KEYS[index]]?.click());
        shaftRef.current = shaft;
        shaft.setFrost(glassEnabled && frostEnabled ? frostRadius(frostRef.current.strength) : 0);
        // 引擎根据宿主字体放大底栏。只读未受按压缩放影响的布局高度。
        const root = containerRef.current;
        const measureDock = () => {
          if (dock.offsetHeight > 0) root.style.setProperty('--bt-dock-height', dock.offsetHeight + 'px');
        };
        measureDock();
        const size = win.ResizeObserver && new win.ResizeObserver(measureDock);
        size?.observe(dock);
        // 窗口缩放时引擎已同步更改高度，先行更新可避免等下一帧才调整浮层。
        win.addEventListener('resize', measureDock);
        return () => {
          win.removeEventListener('resize', measureDock);
          size?.disconnect();
          root.style.removeProperty('--bt-dock-height');
          theme?.disconnect();
          darkQuery?.removeEventListener?.('change', syncTheme);
          shaftRef.current = null;
          shaft.destroy();
        };
      }, [glassEnabled]);
      useLayoutEffect(() => { shaftRef.current?.sync(); }, [tab]);
      useLayoutEffect(() => { if (settingsOpen || appearanceOpen) shaftRef.current?.cancel(); }, [settingsOpen, appearanceOpen]);

      // 拖动时只改底板取样、读数与无障碍值，避免每一帧重新渲染整个搜索列表。
      const commitFrost = () => {
        const draft = frostRef.current;
        if (!draft.dirty) return;
        draft.dirty = false;
        if (!saveStr(FROST_LEVEL, draft.strength)) showToast('磨砂强度未保存，仅本次生效', 'error');
      };
      const setFrostPreview = (value, input) => {
        if (!glassEnabled || !frostEnabled || !Number.isFinite(value)) return;
        const strength = Math.max(1, Math.min(100, Math.round(value)));
        if (strength === frostRef.current.strength) return;
        frostRef.current.strength = strength;
        frostRef.current.dirty = true;
        shaftRef.current?.setFrost(frostRadius(strength));
        if (frostLabelRef.current) frostLabelRef.current.textContent = '磨砂强度 ' + strength + '%';
        if (input) {
          if (Number(input.value) !== strength) input.value = String(strength);
          input.setAttribute('aria-valuetext', strength + '%');
        }
        presetGroupRef.current?.querySelectorAll?.('[data-strength]').forEach(btn => {
          btn.setAttribute('aria-pressed', String(Number(btn.dataset.strength) === strength));
        });
      };
      const previewFrost = e => setFrostPreview(Number(e.currentTarget.value), e.currentTarget);
      const toggleGlass = () => {
        commitFrost();
        setGlassEnabled(!glassEnabled);
        if (!saveStr(GLASS_ON, glassEnabled ? '0' : '1')) showToast('玻璃底栏未保存，仅本次生效', 'error');
      };
      const toggleFrost = () => {
        commitFrost();
        const enabled = !frostEnabled;
        setFrostEnabled(enabled);
        shaftRef.current?.setFrost(enabled ? frostRadius(frostRef.current.strength) : 0);
        if (!saveStr(FROST_ON, enabled ? '1' : '0')) showToast('底栏磨砂未保存，仅本次生效', 'error');
      };
      useLayoutEffect(() => {
        if (!settingsOpen && !appearanceOpen) { commitFrost(); return; }
        const input = frostRangeRef.current;
        if (!input?.addEventListener) return;
        // 原生 change 是范围控件的提交事件，覆盖辅助设备只派发 change 的操作。
        const onCommit = e => { previewFrost(e); commitFrost(); };
        input.addEventListener('change', onCommit);
        return () => input.removeEventListener('change', onCommit);
      }, [settingsOpen, appearanceOpen, glassEnabled, frostEnabled]);
      const previewAccent = hex => {
        pendingAccent.current = hex;
        if (accent !== 'custom') setAccent('custom');
        const style = containerRef.current?.style;
        if (style?.setProperty) {
          for (const [name,value] of Object.entries(pickedAccentStyle(hex))) style.setProperty(name,value);
        }
      };
      const commitAccent = (hex = pendingAccent.current) => {
        if (!hex) return;
        pendingAccent.current = '';
        setCustomColor(hex);
        setAccent('custom');
        const colorSaved = loadStr(CUSTOM_ACCENT_KEY,'') === hex || saveStr(CUSTOM_ACCENT_KEY,hex);
        if (!colorSaved || (loadStr(ACCENT_KEY,'') !== 'custom' && !saveStr(ACCENT_KEY,'custom'))) {
          showToast('自定义主题色未保存，仅本次生效','error');
        }
      };
      const closeAppearance = () => {
        commitAccent();
        commitFrost();
        setAppearanceOpen(false);
        setResetAppearance(false);
        focusAfterCommit([() => {
          const trigger = appearanceButtonRef.current;
          const root = containerRef.current;
          // 页面布局可展开到第二屏。Esc 后不能让键盘焦点落在滚动区上方的隐藏按钮。
          if (trigger?.getBoundingClientRect && root?.getBoundingClientRect &&
            trigger.getBoundingClientRect().top < root.getBoundingClientRect().top) root.scrollTop = 0;
          return trigger;
        }]);
      };
      const openAppearance = e => {
        commitFrost();
        setAppearanceOpen(true);
        setResetAppearance(false);
        if (!e?.detail) focusAfterCommit([() => glassSwitchRef.current]);
      };
      const cancelAppearanceReset = () => {
        setResetAppearance(false);
        focusAfterCommit([() => appearanceResetRef.current]);
      };
      const restoreAppearance = () => {
        // 丢弃未提交的旧草稿，避免之后的失焦或关闭把 50% 再覆盖。
        frostRef.current = { strength: 50, dirty: false };
        if (frostRangeRef.current) frostRangeRef.current.value = '50';
        shaftRef.current?.setFrost(frostRadius(50));
        pendingAccent.current = '';
        setAccent('default');
        setPanelGradient(true);
        setGlassEnabled(true);
        setFrostEnabled(true);
        cancelAppearanceReset();
        const saved = [
          saveStr(GLASS_ON, '1'), saveStr(FROST_ON, '1'), saveStr(FROST_LEVEL, '50'), saveStr(ACCENT_KEY, 'default'),
          saveStr(PANEL_GRADIENT, '1'),
        ];
        if (saved.every(Boolean)) showToast('已恢复外观默认设置');
        else showToast('外观已恢复，部分设置未保存', 'error');
      };

      const markCopied = (key, msg) => {
        setCopiedKey(key);
        if (copyTimerRef.current) clearTimeout(copyTimerRef.current);
        copyTimerRef.current = setTimeout(() => setCopiedKey(''), 1600);
        if (msg) showToast(msg);
      };

      const handleCopy = (text, key, msg, onOk) => {
        copyText(text).then((ok) => {
          if (ok) {
            markCopied(key, msg);
            if (onOk) onOk();
          }
          else showToast('复制失败，请手动复制', 'error');
        });
      };

      const clearRoundTimer = () => {
        if (roundTimerRef.current !== null) {
          clearTimeout(roundTimerRef.current);
          roundTimerRef.current = null;
        }
      };

      const clearSubmitTimer = () => {
        if (submitTimerRef.current !== null) {
          clearTimeout(submitTimerRef.current);
          submitTimerRef.current = null;
        }
      };

      // 编辑、清空或恢复输入时，撤销捕获了旧关键词的回车提交。
      const setQuery = value => {
        clearSubmitTimer();
        setDraft(value);
      };

      const abortAllSources = (keep = null) => {
        // 中止在途请求的同时撤销整轮总截止计时器与在途去重标记（新搜索会重新设置）。
        clearRoundTimer();
        roundActiveRef.current = false;
        roundKeyRef.current = '';
        if (runCtrlRef.current) {
          try { runCtrlRef.current.abort(); } catch (e) { /* 忽略 */ }
          runCtrlRef.current = null;
        }
        const map = sourceCtrls.current || {};
        Object.keys(map).forEach((k) => {
          if (keep?.has(k)) return;
          try { if (map[k]) map[k].abort(); } catch (e) { /* 忽略 */ }
          delete map[k];
        });
      };

      // 中止当前健康检测并把请求序号前移：旧请求的 catch / finally 据此判定自己已过期，不再改写状态。
      const cancelHealthCheck = () => {
        healthSeqRef.current += 1;
        if (healthTimerRef.current !== null) {
          clearTimeout(healthTimerRef.current);
          healthTimerRef.current = null;
        }
        const ctrl = healthCtrlRef.current;
        healthCtrlRef.current = null;
        if (ctrl) {
          try { ctrl.abort(); } catch (e) { /* 忽略 */ }
        }
      };

      useEffect(() => () => {
        if (copyTimerRef.current) clearTimeout(copyTimerRef.current);
        if (toastTimerRef.current) clearTimeout(toastTimerRef.current);
        pendingClearRef.current = null;
        confirmFavRef.current = null;
        favReadEpoch.current += 1;
        endFavoriteFile(true);
        clearSubmitTimer();
        reqSeq.current += 1;
        abortAllSources();
        cancelHealthCheck();
      }, []);

      // 关闭设置弹层时同样中止仍在进行的健康检测，避免过期响应回写或下次打开仍显示「测试中…」。
      useEffect(() => {
        if (!settingsOpen) {
          cancelHealthCheck();
          setHealthLoading(false);
        }
      }, [settingsOpen]);
      // 只在用户主动筛选或复测后滚动插件，避免宿主页面跟着滚动、底栏挡住前几条原因。
      useLayoutEffect(() => {
        if (!revealHealthRef.current) return;
        revealHealthRef.current = false;
        const root = containerRef.current;
        const panel = settingsPanelRef.current?.querySelector?.('.bt-p-healthpanel');
        if (!root || !panel) return;
        const box = root.getBoundingClientRect();
        const top = Math.max(0, box.top) + 12;
        const bottom = Math.min(box.bottom, root.ownerDocument.defaultView.innerHeight,
          dockRef.current?.getBoundingClientRect().top ?? box.bottom) - 16;
        if (bottom <= top) return;
        const rows = panel.querySelectorAll('[data-health-id]');
        const last = rows[Math.min(3, rows.length) - 1] || panel;
        const start = panel.getBoundingClientRect().top;
        const end = last.getBoundingClientRect().bottom;
        if (start < top) root.scrollTop += start - top;
        else if (end > bottom) root.scrollTop += Math.min(start - top, end - bottom);
      }, [healthFailedOnly, healthLoading, healthReport, settingsOpen]);
      // 提交后执行最近一次焦点恢复请求：只在有请求时运行，不影响流式结果、收藏窗口化或设置面板内
      // 正常保留的焦点；候选依次尝试，跳过已卸载/禁用的控件（例如清空后变禁用的按钮）。
      useEffect(() => {
        const candidates = pendingFocusRef.current;
        if (!candidates || !candidates.length) return;
        pendingFocusRef.current = null;
        for (let i = 0; i < candidates.length; i++) {
          const entry = candidates[i];
          let el = null;
          try { el = typeof entry === 'function' ? entry() : entry; } catch (e) { el = null; }
          if (focusElementIfUsable(el)) break;
        }
      });

      // 监听容器滚动，控制返回顶部悬浮按钮显隐
      useEffect(() => {
        const el = containerRef.current;
        if (!el || !el.addEventListener) return;
        const onScroll = () => {
          const top = el.scrollTop;
          setShowBackTop(top > 360);
          // 用户滚回顶部时自动应用一次被冻结的最新结果（不强求点击胶囊）。
          if (top <= STREAM_FREEZE_SCROLL_TOP && streamFreezeRef.current) {
            streamFreezeRef.current = null;
            setPoolTick((t) => t + 1);
          }
        };
        el.addEventListener('scroll', onScroll, { passive: true });
        return () => el.removeEventListener('scroll', onScroll);
      }, []);

      // 阶段60：横滑工具条（来源 chips / 快捷筛选）体验升级——隐藏原生滚动条由 CSS 完成；
      // 这里按滚动位置写入 data-fade（left/right/both），鼠标悬停时把竖向滚轮转为横滑，到达边界后放行页面纵向滚动。
      // MutationObserver 负责搜索面板重新挂载后的新 .bt-p-hscroll 节点，ResizeObserver 负责宽度/内容变化后的边缘重算；
      // 在 React 桩/无 DOM 环境下安全跳过。
      useEffect(() => {
        const root = containerRef.current;
        if (!root || typeof root.querySelectorAll !== 'function') return undefined;
        if (typeof root.addEventListener !== 'function') return undefined;
        const bound = new Map();
        const sync = (el) => {
          const max = Math.max(0, el.scrollWidth - el.clientWidth);
          const left = max > 1 && el.scrollLeft > 1;
          const right = max > 1 && el.scrollLeft < max - 1;
          const fade = !left && !right ? '' : (left && right ? 'both' : (left ? 'left' : 'right'));
          if (el.__btHScrollFade !== fade) {
            el.__btHScrollFade = fade;
            if (fade) el.setAttribute('data-fade', fade); else el.removeAttribute('data-fade');
          }
        };
        const onWheel = (e) => {
          const el = e.currentTarget;
          if (!el || e.ctrlKey || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
          if (!e.deltaY) return;
          const max = el.scrollWidth - el.clientWidth;
          if (max <= 1) return;
          if (e.deltaY > 0 ? el.scrollLeft >= max - 1 : el.scrollLeft <= 1) return;
          const unit = e.deltaMode === 1 ? 16 : (e.deltaMode === 2 ? el.clientWidth : 1);
          if (e.preventDefault) e.preventDefault();
          el.scrollLeft += e.deltaY * unit;
          sync(el);
        };
        const bind = (el) => {
          if (!el || bound.has(el) || typeof el.addEventListener !== 'function') return;
          const onScroll = () => sync(el);
          el.addEventListener('scroll', onScroll, { passive: true });
          el.addEventListener('wheel', onWheel, { passive: false });
          let ro = null;
          if (typeof ResizeObserver === 'function') {
            ro = new ResizeObserver(() => sync(el));
            ro.observe(el);
          }
          bound.set(el, { onScroll, ro });
          sync(el);
        };
        const unbind = (el) => {
          const entry = bound.get(el);
          if (!entry) return;
          if (typeof el.removeEventListener === 'function') {
            el.removeEventListener('scroll', entry.onScroll);
            el.removeEventListener('wheel', onWheel);
          }
          if (entry.ro) entry.ro.disconnect();
          bound.delete(el);
        };
        const scan = (node) => {
          if (!node || node.nodeType !== 1) return;
          if (node.matches && node.matches('.bt-p-hscroll')) bind(node);
          if (node.querySelectorAll) {
            const list = node.querySelectorAll('.bt-p-hscroll');
            for (let i = 0; i < list.length; i += 1) bind(list[i]);
          }
        };
        const unscan = (node) => {
          if (!node || node.nodeType !== 1) return;
          if (node.matches && node.matches('.bt-p-hscroll')) unbind(node);
          if (node.querySelectorAll) {
            const list = node.querySelectorAll('.bt-p-hscroll');
            for (let i = 0; i < list.length; i += 1) unbind(list[i]);
          }
        };
        scan(root);
        let mo = null;
        if (typeof MutationObserver === 'function') {
          mo = new MutationObserver((records) => {
            for (const rec of records) {
              for (const added of rec.addedNodes) scan(added);
              for (const removed of rec.removedNodes) unscan(removed);
            }
          });
          mo.observe(root, { childList: true, subtree: true });
        }
        const onResize = () => { bound.forEach((entry, el) => sync(el)); };
        if (typeof window !== 'undefined' && window.addEventListener) window.addEventListener('resize', onResize);
        return () => {
          if (mo) mo.disconnect();
          if (typeof window !== 'undefined' && window.removeEventListener) window.removeEventListener('resize', onResize);
          bound.forEach((entry, el) => {
            if (typeof el.removeEventListener === 'function') {
              el.removeEventListener('scroll', entry.onScroll);
              el.removeEventListener('wheel', onWheel);
            }
            if (entry.ro) entry.ro.disconnect();
          });
          bound.clear();
        };
      }, []);

      // 应用被暂存的最新池：阶段107 起回到第 1 页（多源流式搜索期间始终固定第一页），并回到顶部让用户从最新页开始看。
      const applyStreamUpdate = (opts) => {
        const o = opts || {};
        streamFreezeRef.current = null;
        // 焦点先落到结果区容器（tabIndex=-1）再回顶：胶囊会随冻结解除卸载，
        // 若不转移焦点，键盘按 Enter 应用更新后 activeElement 会掉到 body。
        // 仅用户点击 / 键盘触发时聚焦（默认）；滚动自动应用不调用本函数，避免无端抢焦点。
        if (o.focus !== false) {
          const resultsEl = resultsRef.current;
          if (resultsEl && typeof resultsEl.focus === 'function') {
            try { resultsEl.focus({ preventScroll: true }); } catch (e) { try { resultsEl.focus(); } catch (e2) { /* 忽略 */ } }
          }
        }
        const el = containerRef.current;
        if (el && !o.keepScroll) {
          try { el.scrollTop = 0; } catch (e) { /* 忽略 */ }
        }
        const tp = Math.max(1, (streamInfoRef.current && streamInfoRef.current.totalPages) || 1);
        // 阶段107：应用流式新结果后回到第 1 页（此路径仅用于多源冻结；clm 不使用）。
        setCurPage(source !== 'clm' ? 1 : ((p) => Math.max(1, Math.min(tp, p))));
        setPoolTick((t) => t + 1);
      };

      const scrollToTop = () => {
        // 「↑ 顶部」会在滚回顶部后随 showBackTop=false 卸载：写前登记稳定落点
        // （结果区 → 收藏面板 → 搜索框 → 当前 Tab），提交后由 focusAfterCommit 恢复焦点，绝不落 body。
        focusAfterCommit([
          () => resultsRef.current,
          () => favoritesPanelRef.current,
          () => searchInputRef.current,
          () => tabRefs.current[tab],
        ]);
        const el = containerRef.current;
        if (!el) return;
        try {
          if (el.scrollTo) el.scrollTo({ top: 0, behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
          else el.scrollTop = 0;
        } catch (e) { el.scrollTop = 0; }
      };

      const grabbedSet = useMemo(() => new Set(grabbedList), [grabbedList]);
      const markGrabbed = (items, opts) => {
        const keys = (items || []).filter(row => !resourceIdentity(row).conflict).map(itemKey).filter(Boolean);
        if (!keys.length) return;
        const trigger = opts && opts.trigger;
        setGrabbedList((prev) => {
          const addSet = new Set(keys);
          const next = prev.filter((k) => !addSet.has(k)).concat(Array.from(addSet)).slice(-MAX_GRABBED);
          saveJson(GRABBED_KEY, next);
          return next;
        });
        if (trigger) {
          // 「未取用」筛选激活时，复制磁力成功会把该卡片移出列表（按钮随卡片卸载）：
          // 触发按钮仍在则回原按钮，否则依次回退到结果区 / 结果内筛选 / 搜索框。
          focusAfterCommit([
            () => trigger,
            () => resultsRef.current,
            () => filterInputRef.current,
            () => searchInputRef.current,
          ]);
        }
      };

      const toggleFilterToken = (rawToken, exclude) => {
        const cleaned = String(rawToken || '').trim();
        if (!cleaned) return;
        const tok = cleaned.split(/\s+/)[0];
        if (!tok) return;
        const term = (exclude ? '-' : '') + tok;
        const termLower = term.toLowerCase();
        const inFavorites = tab === 'favorites';
        const updateFilter = inFavorites ? setFavFilter : setFilterText;
        updateFilter((prev) => {
          const parts = String(prev || '').trim().split(/\s+/).filter(Boolean);
          const idx = parts.findIndex((p) => p.toLowerCase() === termLower);
          if (idx >= 0) parts.splice(idx, 1);
          else parts.push(term);
          return parts.join(' ');
        });
        if (inFavorites) setFavVisibleLimit(FAV_PAGE_SIZE);
        else setCurPage(1);
      };

      const focusHistoryHeader = () => focusAfterCommit([
        () => historyClearRef.current, () => historyReloadRef.current, () => tabRefs.current.history,
      ]);
      const focusHistoryNeighbor = (word, items) => {
        const at = history.indexOf(word);
        const neighbor = history.slice(at + 1).find(item => items.includes(item))
          || history.slice(0, at).reverse().find(item => items.includes(item)) || items[0];
        focusAfterCommit([
          () => historyDeleteRefs.current.get(neighbor),
          () => historyReloadRef.current,
          () => tabRefs.current.history,
        ]);
      };
      useEffect(() => {
        if (typeof window === 'undefined' || !window.addEventListener) return;
        const refresh = e => {
          if (e.key !== HISTORY_KEY && e.key !== null) return;
          // 收到较迟的 storage 事件也以此刻的真值为准。
          const latest = readHistory();
          if (latest.raw === historyState.raw && latest.issue === historyState.issue) return;
          const active = containerRef.current?.ownerDocument?.activeElement;
          if (active) {
            for (const [word, button] of historyDeleteRefs.current) {
              if (button.parentElement?.contains(active) && !latest.items.includes(word)) {
                focusHistoryNeighbor(word, latest.items);
                break;
              }
            }
            if ((active === historyClearRef.current && !latest.items.length) ||
                historyCancelRef.current?.parentElement?.contains(active)) focusHistoryHeader();
          }
          setHistoryState(latest);
          if (clearPrompt) {
            dismissClearHistory();
            showToast('搜索历史已变化，未清空，请核对后重试', 'warn');
          }
        };
        window.addEventListener('storage', refresh);
        return () => window.removeEventListener('storage', refresh);
      }, [historyState, clearPrompt]);

      const changeHistory = (action, trigger) => {
        const complete = latest => {
          if (action.kind === 'clear') {
            if (pendingClearRef.current !== action) return;
            dismissClearHistory();
          }
          setHistoryState(latest);
          const warning = latest.issue || latest.warning;
          if (warning) showToast(warning, 'warn');
          else if (action.kind === 'clear') showToast('已清空历史（已保留收藏标签）');
          // 等锁时用户可能已切页或移动焦点，不抢走后来选择的控件。
          if (action.kind === 'add' || trigger?.isConnected === false) return;
          const active = trigger?.ownerDocument?.activeElement;
          if (active && active !== trigger && active !== trigger.ownerDocument.body) return;
          if (action.kind === 'clear') focusHistoryHeader();
          else if (!latest.items.includes(action.word)) focusHistoryNeighbor(action.word, latest.items);
        };
        const commit = () => {
          // 等锁期间取消、切页、卸载或外部刷新均会撤回这次确认。新确认不能复用旧回调。
          if (action.kind === 'clear' && pendingClearRef.current !== action) return;
          complete(updateHistory(action));
        };
        const blocked = () => complete({ ...readHistory(), warning: '未能取得历史写入权限，请刷新后重试' });
        try {
          if (typeof navigator !== 'undefined' && navigator.locks?.request) {
            return navigator.locks.request(HISTORY_KEY, commit).catch(blocked);
          }
        } catch { return blocked(); }
        commit();
      };
      const removeHistoryItem = (word, trigger) => {
        dismissClearHistory();
        return changeHistory({ kind: 'remove', word }, trigger);
      };
      const askClearHistory = () => {
        const latest = readHistory();
        if (latest.issue || latest.raw !== historyState.raw) {
          setHistoryState(latest);
          showToast(latest.issue || '搜索历史已变化，请核对后重新确认', 'warn');
          focusHistoryHeader();
          return;
        }
        const prompt = { snapshot: latest };
        pendingClearRef.current = prompt;
        setClearPrompt(prompt);
        focusAfterCommit([() => historyCancelRef.current]);
      };
      const cancelClearHistory = () => {
        dismissClearHistory();
        setHistoryState(readHistory());
        focusHistoryHeader();
      };
      const clearHistory = e => {
        if (!clearPrompt || clearPrompt.kind || pendingClearRef.current !== clearPrompt) return;
        const action = { kind: 'clear', snapshot: clearPrompt.snapshot };
        pendingClearRef.current = action;
        setClearPrompt(action);
        return changeHistory(action, e?.currentTarget);
      };

      // 搜索历史收藏标签：大小写不敏感去重、新收藏在前；清空历史不会删除标签。
      const favoriteTagSet = useMemo(() => new Set(favoriteTags.map((t) => t.toLowerCase())), [favoriteTags]);
      const hasFavoriteTag = (kw) => favoriteTagSet.has(String(kw == null ? '' : kw).trim().toLowerCase());

      const panelToken = useRef(Symbol());
      // storage 只通知其他文档，同一宿主内的不同面板另发无数据的刷新通知。
      const notifyCollection = key => {
        if (typeof window === 'undefined' || !window.CustomEvent || !window.dispatchEvent) return;
        window.dispatchEvent(new window.CustomEvent('bt-search-collection-change', {
          detail: { key, sender: panelToken.current },
        }));
      };
      // 等锁期间焦点可能已经移到另一面板或窗口。仅在原控件仍持有焦点时恢复相邻控件。
      const canRestoreCollectionFocus = trigger => trigger && trigger.isConnected !== false
        && (!trigger.ownerDocument || trigger.ownerDocument.activeElement === trigger);
      const focusTagNeighbor = word => {
        const idx = favoriteTags.indexOf(word);
        const neighbors = favoriteTags.slice(idx + 1).concat(favoriteTags.slice(0, idx).reverse());
        focusAfterCommit([
          () => neighbors.map(t => favTagRemoveRefs.current.get(t)).find(Boolean),
          () => favTagRemoveRefs.current.values().next().value,
          () => (tab === 'history' ? tabRefs.current.history : null),
          () => searchInputRef.current,
          () => tabRefs.current[tab],
        ]);
      };
      const changeFavoriteTag = (raw, remove, trigger) => {
        const clean = String(raw == null ? '' : raw).trim();
        if (!clean) return showToast('标签不能为空');
        const key = clean.toLowerCase();
        const target = remove && favoriteTags.find(tag => tag.toLowerCase() === key);
        // 保留用户点选时的添加或移除意图，拿锁后不得按新状态再次反转。
        const action = () => {
          const finish = (state, message, tone = 'warn') => {
            if (!state.issue) {
              setTagState(state);
              if (canRestoreCollectionFocus(trigger) && !state.items.includes(target)) focusTagNeighbor(target);
            }
            showToast(state.issue || message, state.issue ? 'error' : tone);
          };
          const current = readFavoriteTags();
          if (current.issue) return finish(current);
          const index = current.items.findIndex(tag => tag.toLowerCase() === key);
          if (remove && index < 0) return finish(current, '该标签已不存在，已刷新列表');
          if (remove && current.items[index] !== target) return finish(current, '标签已变化，已刷新列表，请核对后再操作');
          if (!remove && index >= 0) return finish(current, '已在收藏标签中');
          const updated = remove ? current.items.filter((_, i) => i !== index)
            : [clean, ...current.items].slice(0, MAX_FAVORITE_TAGS);
          const before = readFavoriteTags();
          if (before.issue || before.raw !== current.raw) return finish(before, '收藏标签已变化，未写入，请重试');
          const value = JSON.stringify(updated);
          try { localStorage.setItem(FAVORITE_TAGS_KEY, value); }
          catch { return finish(readFavoriteTags(), (remove ? '移除标签失败' : '保存标签失败') + '：本地存储不可用或空间已满', 'error'); }
          const after = readFavoriteTags();
          if (after.issue || after.raw !== value) return finish(after, '未能确认收藏标签已保存，请核对后重试');
          finish(after, remove ? '已移除标签' : '已收藏标签：' + clean, 'ok');
          notifyCollection(FAVORITE_TAGS_KEY);
        };
        return withCollectionLock(FAVORITE_TAGS_KEY, action, () => showToast('无法取得标签写入权限，请重试', 'warn'));
      };
      const removeFavoriteTag = (raw, opts) => changeFavoriteTag(raw, true, opts?.trigger);
      const toggleFavoriteTag = kw => changeFavoriteTag(kw, hasFavoriteTag(kw));

      // 只在展示副本上隔离历史冲突，原始收藏仍用于持久化与 JSON 备份。
      const favoriteRows = useMemo(() => {
        const identities = groupIdentities(favorites);
        return favorites.map((r, i) => identities[i].conflict ? checkedResource(r, identities[i]) : r);
      }, [favorites]);
      const favKeySet = useMemo(() => new Set(favoriteRows.map(itemKey)), [favoriteRows]);
      // 原文与可展示的子集始终分开。读错后只有用户主动重新读取才能解除保护。
      const displayFavorites = (state) => {
        favoritesRef.current = state;
        setFavoritesState(state);
      };
      // 只在当前面板内留一份未提交内容，不另写临时库或在重启、切页、恢复权限时自动保存。
      const rememberPendingFavorite = request => {
        pendingFavoriteRef.current = request;
        setPendingFavorite(request);
      };
      const replaceFavoritesRead = (state) => {
        favReadEpoch.current += 1; // 上次读取期间选择的导入文件不能在恢复后继续写入。
        if (fileJobRef.current?.kind === 'import') invalidatedImportRef.current = true;
        endFavoriteFile();
        dropImportPreview();
        const wasRetrying = !!pendingFavoriteRef.current;
        rememberPendingFavorite(null);
        displayFavorites(state);
        setConfirmClearFav(false);
        setFavVisibleLimit(FAV_PAGE_SIZE);
        if (tab === 'favorites') focusAfterCommit([
          () => favReloadRef.current, () => favoritesPanelRef.current, () => tabRefs.current.favorites,
        ]);
        else if (wasRetrying) focusAfterCommit([() => tabRefs.current[tab]]);
      };
      const rereadFavorites = () => {
        const state = loadFavoritesState();
        replaceFavoritesRead(state);
        if (state.issue) showToast('收藏仍无法完整读取，继续保留原数据', 'warn');
        else {
          showToast('已重新读取 ' + state.items.length + ' 条收藏，未修改原数据' + (invalidatedImportRef.current ? '，已取消导入' : ''));
          invalidatedImportRef.current = false;
        }
      };
      const warnFavoritesProtected = () => showToast('无法完整读取收藏，已保留原数据。请到收藏页重新读取', 'error');
      const favoritesReadable = () => {
        // 打开面板后，存储也可能变得无法读取或损坏。写入和完整备份前再次核对。
        if (!favoritesRef.current.issue) {
          const state = loadFavoritesState(favoritesRef.current);
          if (!state.issue && state.raw === favoritesRef.current.raw) return true;
          replaceFavoritesRead(state);
          if (!state.issue) {
            showToast('收藏内容已变化，已重新读取。请核对后再操作', 'warn');
            return false;
          }
        }
        warnFavoritesProtected();
        return false;
      };
      const focusFavoriteNeighbor = (key, trigger) => {
        const keys = sortedFavorites.map(itemKey);
        const idx = keys.indexOf(key);
        const neighbors = keys.slice(idx + 1).concat(keys.slice(0, idx).reverse());
        focusAfterCommit([
          () => trigger,
          () => neighbors.map(k => favStarRefs.current.get(k)).find(Boolean),
          () => favStarRefs.current.values().next().value,
          () => tabRefs.current.favorites,
        ]);
      };
      const refreshFavoriteState = state => {
        const previous = favoritesRef.current;
        if (previous.issue || (state.raw === previous.raw && !state.issue)) return;
        const active = containerRef.current?.ownerDocument?.activeElement;
        if (state.issue || pendingFavoriteRef.current) {
          replaceFavoritesRead(state);
          if (state.issue) warnFavoritesProtected();
          else showToast('收藏内容已变化，未重试，请核对后再操作', 'warn');
          return;
        }
        if (tab === 'favorites' && active) {
          for (const [key, star] of favStarRefs.current) {
            if (star.closest?.('.bt-p-card')?.contains(active)) {
              focusAfterCommit([() => active]);
              if (!state.items.some(item => itemKey(item) === key)) focusFavoriteNeighbor(key);
              break;
            }
          }
          if (active === clearFavButtonRef.current && !state.items.length) focusFavoritesPanel();
        }
        displayFavorites(state);
        if (importPreviewRef.current) {
          cancelImportPreview();
          showToast('收藏内容已变化，未导入，请重新选择文件', 'warn');
        }
        if (confirmFavRef.current) {
          if (clearFavCancelRef.current?.parentElement?.contains(active)) focusClearFavButton();
          setConfirmClearFav(false);
          showToast('收藏内容已变化，未清空，请重新确认', 'warn');
        }
      };
      const favoriteLock = run => withCollectionLock(FAVORITES_KEY, run,
        () => showToast('无法取得收藏写入权限，请重试', 'warn'));
      const withLatestFavorites = (plan, valid) => favoriteLock(() => {
        if (valid && !valid()) return;
        if (favoritesRef.current.issue) return warnFavoritesProtected();
        const state = loadFavoritesState(favoritesRef.current);
        const retrying = pendingFavoriteRef.current;
        refreshFavoriteState(state);
        if (state.issue || (retrying && !pendingFavoriteRef.current) || (valid && !valid())) return;
        return plan(state.items);
      });
      const focusFavoritesPanel = () => focusAfterCommit([
        () => favoritesPanelRef.current, () => tabRefs.current.favorites,
      ]);
      const focusClearFavButton = () => focusAfterCommit([
        () => clearFavButtonRef.current, () => favoritesPanelRef.current, () => tabRefs.current.favorites,
      ]);
      const askClearFavorites = () => {
        if (!favoritesReadable()) return;
        dropImportPreview();
        setConfirmClearFav({ raw: favoritesState.raw, count: favorites.length });
        focusAfterCommit([() => clearFavCancelRef.current]);
      };
      const cancelClearFavorites = () => {
        setConfirmClearFav(false);
        if (pendingFavoriteRef.current?.kind === 'clear') rememberPendingFavorite(null);
        focusClearFavButton();
      };
      const clearFavorites = () => {
        if (!confirmClearFav || confirmFavRef.current !== confirmClearFav) return;
        return withLatestFavorites(() => {
          if (favoritesRef.current.raw !== confirmClearFav.raw) {
            cancelClearFavorites();
            return showToast('收藏内容已变化，未清空，请重新确认', 'warn');
          }
          if (writeFavorites([], {
            kind: 'clear', summary: '清空全部 ' + confirmClearFav.count + ' 条收藏',
            failure: '清空收藏失败', success: '已清空收藏',
          })) focusFavoritesPanel();
        }, () => confirmFavRef.current === confirmClearFav);
      };

      const warnPendingFavorite = () => {
        showToast('上次收藏保存失败，请先重试保存或放弃，再执行新操作', 'warn');
        focusAfterCommit([() => retryFavoriteRef.current]);
      };
      const finishFavoriteRetry = () => focusAfterCommit([
        () => tabRefs.current[tab], () => favoritesPanelRef.current, () => resultsRef.current,
      ]);
      const discardFavorite = request => {
        if (pendingFavoriteRef.current !== request) return;
        rememberPendingFavorite(null);
        favReadEpoch.current += 1;
        endFavoriteFile();
        setConfirmClearFav(false);
        finishFavoriteRetry();
        showToast('已放弃本次操作，未修改收藏');
      };
      const commitFavorite = (request, retry) => {
        // 快照被提交、放弃或替换后，旧控件即使再触发也不能重复提交。
        if (retry && pendingFavoriteRef.current !== request) return false;
        if (!favoritesReadable()) return false;
        const refused = reason => {
          rememberPendingFavorite({ ...request, reason });
          showToast((request.failure || '保存收藏失败') + '：' + reason, 'error');
          focusAfterCommit([() => retryFavoriteRef.current]);
          return false;
        };
        try {
          localStorage.setItem(FAVORITES_KEY, request.raw);
        } catch (error) {
          const name = error?.name;
          if (name === 'QuotaExceededError') return refused('存储空间或配额不足');
          if (name === 'SecurityError' || name === 'NotAllowedError') return refused('请检查存储权限');
          return refused('请检查存储权限和可用空间');
        }
        // 宿主可能静默拒写。读回异常时沿用只读保护，不能把未核实的结果当作成功或再次覆盖。
        const stored = loadFavoritesState(request.items ? { items: request.items, raw: request.raw } : null);
        if (stored.issue || stored.raw !== request.raw) {
          if (!stored.issue && stored.raw === favoritesRef.current.raw) return refused('存储未接受本次修改');
          replaceFavoritesRead(stored);
          if (stored.issue) warnFavoritesProtected();
          else showToast('收藏内容已变化，无法确认保存结果，请核对后再操作', 'warn');
          return false;
        }
        rememberPendingFavorite(null);
        if (request.kind === 'clear' || request.kind === 'import') {
          favReadEpoch.current += 1;
          endFavoriteFile();
        }
        dropImportPreview();
        displayFavorites(stored);
        notifyCollection(FAVORITES_KEY);
        setConfirmClearFav(false);
        if (request.kind === 'import' || request.kind === 'clear') setFavVisibleLimit(FAV_PAGE_SIZE);
        if (request.success) showToast(request.success, request.tone);
        else if (retry) showToast(request.kind === 'add' ? '已加入收藏' : '已取消收藏');
        if (retry) finishFavoriteRetry();
        return true;
      };
      const writeFavorites = (items, details) => {
        if (!items.every(isFavoriteRecord)) {
          showToast('保存收藏失败：收藏内容格式异常', 'error');
          return false;
        }
        let raw;
        try { raw = JSON.stringify(items); }
        catch (_) { showToast('保存收藏失败：收藏内容格式异常', 'error'); return false; }
        const previous = pendingFavoriteRef.current;
        if (previous) {
          if (details.kind === previous.kind && raw === previous.raw) return commitFavorite(previous, true);
          warnPendingFavorite();
          return false;
        }
        return commitFavorite({ ...details, raw }, false);
      };
      useLayoutEffect(() => {
        // 固定工具条可从列表中段唤起导入，焦点不能落在视口上方的确认区。
        if (!importPreview && !fileView) return;
        const root = containerRef.current;
        if (root && root.scrollTop > 0) root.scrollTop = 0;
        setBarsHidden(false);
      }, [importPreview, fileView?.id]);
      const focusImportButton = () => focusAfterCommit([
        () => importButtonRef.current, () => favoritesPanelRef.current, () => tabRefs.current.favorites,
      ]);
      const cancelImportPreview = () => {
        if (!importPreviewRef.current) return;
        favReadEpoch.current += 1;
        dropImportPreview();
        focusImportButton();
      };
      const saveImport = (plan, current) => {
        if (pendingFavoriteRef.current) return warnPendingFavorite();
        return commitFavorite({
          kind: 'import', summary: '导入 ' + plan.additions.length + ' 条收藏', failure: '导入失败',
          raw: plan.serialized, items: plan.additions.concat(current), ...plan.outcome,
        }, false);
      };
      const confirmImport = plan => {
        const valid = () => importPreviewRef.current === plan && favReadEpoch.current === plan.epoch;
        if (!valid()) return;
        return withLatestFavorites(current => {
          dropImportPreview();
          if (favoritesRef.current.raw !== plan.raw) {
            focusImportButton();
            return showToast('收藏内容已变化，未导入，请重新选择文件', 'warn');
          }
          if (saveImport(plan, current)) focusImportButton();
        }, valid);
      };

      const focusTransferButton = job => {
        if (job.kind === 'import') focusImportButton();
        else focusAfterCommit([() => backupButtonRef.current, () => favoritesPanelRef.current]);
      };
      const showTransfer = (job, message, retry = false) => {
        if (fileJobLive(job)) setFileView({ id: job.id, kind: job.kind, message, retry });
      };
      const failTransfer = (job, message, retry = false) => {
        if (!fileJobLive(job)) return;
        const description = (job.kind === 'import' ? '导入失败：' : '备份失败：') + message;
        if (retry) {
          showTransfer(job, description, true);
          focusAfterCommit([() => fileActionRef.current]);
        } else {
          endFavoriteFile();
          focusTransferButton(job);
        }
        showToast(description, 'error');
      };
      const cancelTransfer = id => {
        const job = fileJobRef.current;
        if (!job || job.id !== id) return;
        favReadEpoch.current += 1;
        endFavoriteFile();
        focusTransferButton(job);
        showToast(job.kind === 'import' ? '已取消导入，未修改收藏' : '已取消备份，未导出文件');
      };
      const processTransfer = job => {
        if (!fileJobLive(job)) return;
        const exporting = job.kind === 'export';
        const snapshot = exporting ? job.snapshot : loadFavoritesState(favoritesRef.current);
        if (snapshot.issue) {
          replaceFavoritesRead(snapshot);
          return warnFavoritesProtected();
        }
        showTransfer(job, exporting ? '正在生成备份' : '正在检查并合并收藏');
        const fail = message => failTransfer(job, message, true);
        const input = { kind: job.kind, raw: snapshot.raw, content: job.content, prior: job.prior, exportedAt: job.exportedAt };
        processFavoriteFile(job, input, result => {
          if (!fileJobLive(job)) return;
          if (result.error) return failTransfer(job, result.error);
          if (exporting) {
            if (!downloadTextFile('bt-favorites.json', result.text)) return fail('无法下载文件');
            endFavoriteFile();
            focusTransferButton(job);
            return showToast('已备份 bt-favorites.json');
          }
          // 文件读取和后台计算都不占用写锁。拿锁后若快照变动，先释放锁，再用新原件重算。
          showTransfer(job, '正在等待保存');
          withCollectionLock(FAVORITES_KEY, () => {
            if (!fileJobLive(job)) return;
            const latest = loadFavoritesState(favoritesRef.current);
            refreshFavoriteState(latest);
            if (!fileJobLive(job) || latest.issue) return;
            if (pendingFavoriteRef.current) return fail('请先处理上次未保存的收藏');
            if (latest.raw !== snapshot.raw) {
              if (++job.changes > 3) return fail('收藏持续变化，请核对后重试');
              const timer = setTimeout(() => processTransfer(job), 0);
              job.stop = () => clearTimeout(timer);
              return;
            }
            endFavoriteFile();
            if (result.notice) {
              focusImportButton();
              return showToast(result.notice, 'warn');
            }
            if (!result.summary) {
              if (saveImport(result, latest.items)) focusImportButton();
              return;
            }
            const plan = { ...result, epoch: job.epoch, raw: latest.raw };
            setConfirmClearFav(false);
            importPreviewRef.current = plan;
            setImportPreview(plan);
            focusAfterCommit([() => importCancelRef.current]);
          }, () => fail('无法取得收藏写入权限，请重试'));
        }, fail, () => showTransfer(job, '后台线程不可用，正在分段处理'));
      };
      const startTransfer = options => {
        endFavoriteFile();
        dropImportPreview();
        setConfirmClearFav(false);
        const job = { ...options, id: Symbol(), changes: 0, epoch: ++favReadEpoch.current };
        fileJobRef.current = job;
        focusAfterCommit([() => fileActionRef.current]);
        if (job.kind === 'export') return processTransfer(job);
        const file = job.file;
        if (file.size > FAVORITE_FILE_LIMIT) return failTransfer(job, '文件超过 16 MiB');
        showTransfer(job, '正在读取收藏文件');
        try {
          const reader = new FileReader();
          job.reader = reader;
          const reading = () => fileJobLive(job) && job.reader === reader;
          const failed = message => {
            if (!reading()) return;
            job.reader = null;
            failTransfer(job, message, true);
          };
          reader.onload = () => {
            if (!reading()) return;
            job.reader = null;
            const content = reader.result;
            if (typeof content !== 'string' && !(content instanceof ArrayBuffer)) return failTransfer(job, '无法读取文件', true);
            if (content.byteLength > FAVORITE_FILE_LIMIT) return failTransfer(job, '文件超过 16 MiB');
            job.content = content;
            processTransfer(job);
          };
          reader.onerror = () => failed('无法读取文件');
          reader.onabort = () => failed('已取消读取');
          reader.onprogress = e => {
            if (!reading() || e.loaded <= FAVORITE_FILE_LIMIT) return;
            failTransfer(job, '文件超过 16 MiB');
          };
          // Native FileReader 的 I/O 异步执行。未知长度也只请求上限加一字节。
          const part = file.slice ? file.slice(0, FAVORITE_FILE_LIMIT + 1) : file;
          if (reader.readAsArrayBuffer && typeof TextDecoder === 'function') reader.readAsArrayBuffer(part);
          else reader.readAsText(part, 'UTF-8');
        } catch { failTransfer(job, '无法读取文件', true); }
      };
      const retryTransfer = id => {
        const job = fileJobRef.current;
        if (!job || job.id !== id || !fileJobLive(job)) return;
        if (job.kind === 'export') return startTransfer({ kind: job.kind, snapshot: job.snapshot, exportedAt: job.exportedAt });
        if (pendingFavoriteRef.current) return warnPendingFavorite();
        const latest = loadFavoritesState(favoritesRef.current);
        if (latest.issue) {
          replaceFavoritesRead(latest);
          return warnFavoritesProtected();
        }
        startTransfer({ kind: job.kind, file: job.file, prior: new Set([...job.prior, ...favoriteKeys(latest.items)]) });
      };

      const toggleFavorite = (r, opts) => {
        if (favoritesBlocked) return warnFavoritesProtected();
        const key = itemKey(r);
        const wasFav = favKeySet.has(key);
        const fromList = tab === 'favorites' && favoriteRows.includes(r);
        const trigger = opts?.trigger;
        const index = fromList ? favoriteRows.indexOf(r) : favoriteRows.findIndex(row => itemKey(row) === key);
        // 冲突旧藏在页面上会屏蔽磁力与哈希，取原始条目作指纹，避免误删同 id 或同哈希的另一条。
        const original = wasFav && JSON.stringify(favorites[index]);
        return withLatestFavorites(current => {
          if (!fromList && groupIdentities(current.concat(r))[current.length].conflict) {
            return showToast('资源标识冲突，未更改收藏', 'warn');
          }
          let updated;
          if (wasFav) {
            const match = current === favorites ? index : current.findIndex(row => JSON.stringify(row) === original);
            if (match < 0) {
              if (fromList && canRestoreCollectionFocus(trigger)) focusFavoriteNeighbor(key, trigger);
              return showToast('该收藏已不存在或已变化，已刷新列表', 'warn');
            }
            updated = current.filter((_, i) => i !== match);
          } else {
            if (favoriteKeys(current).has(key)) return showToast('该资源已在收藏中');
            if (current.length >= MAX_FAVORITES) {
              return showToast('收藏已满（上限 ' + MAX_FAVORITES + ' 条），请先清理后再添加', 'warn');
            }
            updated = [toFavRecord(r)].concat(current);
          }
          if (!writeFavorites(updated, {
            kind: wasFav ? 'remove' : 'add',
            summary: (wasFav ? '取消收藏' : '加入收藏') + ' · ' + r.title,
          })) return;
          if (wasFav && fromList && canRestoreCollectionFocus(trigger)) focusFavoriteNeighbor(key, trigger);
        });
      };

      const addFavoritesBatch = items => withLatestFavorites(current => {
        if (favoritesBlocked) return warnFavoritesProtected();
        const remaining = Math.max(0, MAX_FAVORITES - current.length);
        const existing = new Set([...favKeySet, ...favoriteKeys(current)]);
        const candidates = (items || []).filter(r => r && typeof r === 'object');
        const identities = groupIdentities(current.concat(candidates)).slice(current.length);
        const additions = [];
        let skippedDup = 0;
        let skippedCap = 0;
        let conflicts = 0;
        for (const [i, r] of candidates.entries()) {
          if (identities[i].conflict) { conflicts++; continue; }
          const k = itemKey(r);
          if (existing.has(k)) { skippedDup += 1; continue; }
          if (additions.length >= remaining) { skippedCap += 1; continue; }
          existing.add(k);
          additions.push(toFavRecord(r));
        }
        if (!additions.length) {
          if (conflicts) return showToast('资源标识冲突 ' + conflicts + ' 条，未新增收藏', 'warn');
          if (skippedCap > 0) {
            const details = [];
            if (skippedDup > 0) details.push('重复 ' + skippedDup);
            details.push('超上限 ' + skippedCap);
            showToast('收藏已满（上限 ' + MAX_FAVORITES + ' 条），未新增，跳过 ' + (skippedDup + skippedCap) + ' 条（' + details.join('，') + '）', 'warn');
          } else {
            showToast('选中条目已在收藏中');
          }
          return;
        }
        const updated = additions.concat(current);
        writeFavorites(updated, {
          kind: 'batch', summary: '批量收藏 ' + additions.length + ' 条',
          ...favoriteTransferResult('已加入收藏', additions.length, skippedDup, skippedCap, 0, conflicts),
        });
      });

      // ------------------------------------------------------------------
      // 网络层：每个请求有独立 AbortController + 超时，始终在 finally 清理
      // ------------------------------------------------------------------
      const fetchHost = async ({ kw, src, md, tp, offset, limit, st, mirrors, noCache, signal, timeoutMs }) => {
        const typeParam = tp && tp !== 'all' ? tp : '';
        let url = HOST_API
          + '?q=' + encodeURIComponent(kw)
          + '&source=' + encodeURIComponent(src)
          + '&type=' + encodeURIComponent(typeParam)
          + '&mode=' + encodeURIComponent(md)
          + '&sort=' + encodeURIComponent(st)
          + '&offset=' + (offset || 0)
          + '&limit=' + (limit || DEFAULT_PAGE_SIZE);
        if (src === 'clm' && mirrors) url += '&mirrors=' + encodeURIComponent(mirrors);
        if (noCache) url += '&nocache=1';

        const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        const abortError = () => {
          const err = new Error('已取消');
          err.name = 'AbortError';
          return err;
        };
        let timedOut = false;
        let timer = null;
        let onOuterAbort = null;
        let rejectGuard = null;
        // 阶段39（F1）：某些 fetch 实现 / polyfill / 旧 WebView / 测试替身不响应 abort——只用
        // ctrl.abort() 超时会让该源永久停留在 loading。这里用独立 guard Promise 保证「到点」或
        // 「外层取消」时调用方立刻以 TimeoutError / AbortError 落定（同时仍 abort 底层 fetch），
        // finally 清理定时器与监听。与 fetchAnimesDirect 的 guard 同款。
        const guard = new Promise((_, reject) => { rejectGuard = reject; });
        guard.catch(() => {});
        try {
          if (signal) {
            onOuterAbort = () => {
              try { if (ctrl) ctrl.abort(); } catch (e) {}
              rejectGuard(abortError());
            };
            if (signal.aborted) onOuterAbort();
            else signal.addEventListener('abort', onOuterAbort, { once: true });
          }
          timer = setTimeout(() => {
            timedOut = true;
            try { if (ctrl) ctrl.abort(); } catch (e) {}
            const te = new Error('请求超时');
            te.name = 'TimeoutError';
            rejectGuard(te);
          }, timeoutMs || SOURCE_TIMEOUT_MS);
          const work = (async () => {
            const resp = await fetch(url, {
              signal: ctrl ? ctrl.signal : undefined,
              headers: { Accept: 'application/json' },
            });
            let data = null;
            try { data = await resp.json(); } catch (e) { data = null; }
            if (!resp.ok) {
              const first = data && data.errors && data.errors[0];
              const failure = new Error((first && first.message) || ('HTTP ' + resp.status));
              // Host 明确拒绝、限流或参数不合法时，不可改走浏览器直连。
              failure.noDirect = first?.code === 'invalid' || [400,401,403,407,429,451].includes(resp.status);
              throw failure;
            }
            // 阶段 94：结果与错误数组统一归一（过滤非对象行、收敛 errors），畸形载荷抛中文格式异常。
            const normalized = normalizeSearchPayload(data);
            if (!normalized) throw new Error('返回格式异常');
            return normalized;
          })();
          // 超时 / 取消之后 work 才拒绝也不能变成未处理拒绝。
          work.catch(() => {});
          return await Promise.race([work, guard]);
        } catch (err) {
          if (signal && signal.aborted) throw abortError();
          if (timedOut) {
            const te = new Error('请求超时');
            te.name = 'TimeoutError';
            throw te;
          }
          throw err;
        } finally {
          if (timer) { clearTimeout(timer); timer = null; }
          if (signal && onOuterAbort) signal.removeEventListener('abort', onOuterAbort);
        }
      };

      const fetchAnimesDirect = async (kw, md, signal, timeoutMs) => {
        const url = ANIMES_API + '?search=' + encodeURIComponent(kw) + '&limit=50';
        const abortError = () => {
          const err = new Error('已取消');
          err.name = 'AbortError';
          return err;
        };
        if (signal && signal.aborted) throw abortError();
        // 与 fetchHost 等价的外层超时：Host 路由失败后的直连兜底也必须有自己的预算，
        // 否则直连网络挂起时 animes 会永久 loading（anyLoading 恒真、runSearch 不结束）。
        const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        let timedOut = false;
        let timer = null;
        let onOuterAbort = null;
        let rejectGuard = null;
        // 某些网络实现 / 测试替身不响应 abort：用独立 guard Promise 保证到点或取消时调用方
        // 立即以 TimeoutError / AbortError 结束，同时仍 abort 底层 fetch；finally 清理定时器与监听。
        const guard = new Promise((_, reject) => { rejectGuard = reject; });
        guard.catch(() => {});
        try {
          if (signal) {
            onOuterAbort = () => {
              try { if (ctrl) ctrl.abort(); } catch (e) {}
              rejectGuard(abortError());
            };
            signal.addEventListener('abort', onOuterAbort, { once: true });
          }
          timer = setTimeout(() => {
            timedOut = true;
            try { if (ctrl) ctrl.abort(); } catch (e) {}
            const te = new Error('请求超时');
            te.name = 'TimeoutError';
            rejectGuard(te);
          }, timeoutMs || SOURCE_TIMEOUT_MS);
          const work = (async () => {
            const resp = await fetch(url, { signal: ctrl ? ctrl.signal : signal });
            if (!resp.ok) throw new Error('HTTP ' + resp.status);
            // 阶段 94：直连兜底也必须防御 200 HTML/空体（resp.json() 抛英文 SyntaxError）与
            // resources 非数组（mapAnimeGarden 抛内部 TypeError），统一中文「返回格式异常」。
            let data;
            try { data = await resp.json(); } catch (e) { throw new Error('返回格式异常'); }
            if (!data || typeof data !== 'object' || Array.isArray(data) || !Array.isArray(data.resources)) {
              throw new Error('返回格式异常');
            }
            return data;
          })();
          work.catch(() => {});
          const data = await Promise.race([work, guard]);
          let rows = mapAnimeGarden(data.resources);
          if (md === 'precise') rows = rows.filter(buildPreciseMatcher(kw));
          return { results: rows, errors: [] };
        } catch (err) {
          if (signal && signal.aborted) throw abortError();
          if (timedOut) {
            const te = new Error('请求超时');
            te.name = 'TimeoutError';
            throw te;
          }
          if (err && err.name === 'AbortError') throw abortError();
          throw err;
        } finally {
          if (timer) { clearTimeout(timer); timer = null; }
          if (signal && onOuterAbort) signal.removeEventListener('abort', onOuterAbort);
        }
      };

      // 单源执行器：支持流式到达与单源独立重试（不打扰其它源）。
      const fetchSingleSourceIntoPool = async (srcId, opts) => {
        const { kw, md, st, mirrors, noCache, seq, runSignal, roundExpired } = opts;
        if (seq !== reqSeq.current || (runSignal && runSignal.aborted)) return;
        if (roundExpired?.()) return;
        if (sourceCtrls.current[srcId]) {
          try { sourceCtrls.current[srcId].abort(); } catch (e) {}
        }
        const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        sourceCtrls.current[srcId] = ctrl;
        const signal = ctrl ? ctrl.signal : undefined;

        const prior = poolState.bySource[srcId];
        const previous = prior?.items || [];
        const retained = opts.retry ? previous : [];
        poolState.bySource[srcId] = {
          status: 'loading',
          items: previous,
          independentRetry: !!opts.independentRetry,
          fromQueue: !!prior?.queued,
          retryFailure: opts.retry ? (prior?.queued ? prior.retryFailure : prior) : null,
          error: '',
          total: null,
          maxPage: null,
          ms: null,
        };
        setPoolTick((t) => t + 1);

        const t0 = Date.now();
        const timeoutMs = srcId === 'clm' ? CLM_TIMEOUT_MS
          : SLOW_SOURCES.has(srcId) ? SLOW_SOURCE_TIMEOUT_MS : SOURCE_TIMEOUT_MS;
        try {
          let data;
          let direct = false;
          try {
            data = await fetchHost({
              kw, src: srcId, md, tp: '', offset: 0,
              limit: srcId === 'clm' ? CLM_ALL_LIMIT : 100,
              st, mirrors, noCache, signal,
              timeoutMs,
            });
          } catch (hostErr) {
            // 仅 Host 路由等非超时错误可直连，沿用当前请求剩余预算，不重开完整计时。
            if (srcId === 'animes' && hostErr && !hostErr.noDirect && hostErr.name !== 'AbortError' && hostErr.name !== 'TimeoutError' && !(signal && signal.aborted)) {
              if (roundExpired?.()) return;
              const remaining = timeoutMs - Math.max(0, Date.now() - t0);
              if (remaining <= 0) throw new Error('请求超时');
              data = await fetchAnimesDirect(kw, md, signal, remaining);
              direct = true;
            } else {
              throw hostErr;
            }
          }
          if (seq !== reqSeq.current || sourceCtrls.current[srcId] !== ctrl || signal?.aborted || roundExpired?.()) return;
          if (direct) poolState.fallbackNote = 'Host 代理未就绪，动漫花园已自动切换直连。';
          const errs = (data.errors || []).filter((e) => !e.source || e.source === srcId || e.source === 'all');
          const errText = errs.map((e) => friendlyClientErrorMessage(e.message)).filter((v, i, a) => a.indexOf(v) === i).join('；');
          const { items, partialCount, retainedCount } = retryItems(data.results || [], retained, errText);
          // 阶段39（F4）：带 errors 的源即使已返回部分结果也判为 error（保留 items 继续展示）：
          // 计入「失败 N」与「重试全部失败 (N)」，非正常源徽标默认可见并可重试，
          // 不再把「部分成功但有错误」静默计为成功（错误只藏在 title）。
          // 阶段107：记录来源批次到达顺序；流式期间已展示批次保持原位，新到批次追加在后面。
          poolState.arrivalOrder = (poolState.arrivalOrder || []).filter((id) => id !== srcId);
          if (items.length) poolState.arrivalOrder.push(srcId);
          poolState.bySource[srcId] = {
            status: errText ? 'error' : 'ok',
            items,
            partialCount, retainedCount,
            error: errText,
            total: data.total != null ? data.total : null,
            maxPage: data.maxPage != null ? data.maxPage : null,
            ms: Date.now() - t0,
          };
          setPoolTick((t) => t + 1);
        } catch (err) {
          if (seq !== reqSeq.current || sourceCtrls.current[srcId] !== ctrl) return;
          if (roundExpired?.()) return;
          const aborted = (signal && signal.aborted) || (err && err.name === 'AbortError');
          if (!retained.length) poolState.arrivalOrder = poolState.arrivalOrder.filter((id) => id !== srcId);
          poolState.bySource[srcId] = {
            status: aborted ? 'aborted' : 'error',
            items: retained,
            error: aborted ? '已取消' : friendlyClientErrorMessage(err),
            total: null,
            maxPage: null,
            ms: Date.now() - t0,
          };
          setPoolTick((t) => t + 1);
        } finally {
          if (sourceCtrls.current[srcId] === ctrl) delete sourceCtrls.current[srcId];
        }
      };

      // 单源磁力猫服务端窗口翻页（最多 80 页 / 960 条）
      const fetchClmSinglePage = async (pageNo, opts) => {
        const kw = opts.kw;
        const md = opts.md;
        const tp = opts.tp;
        const st = opts.st;
        const ps = opts.ps;
        const mirrors = opts.mirrors;
        const noCache = opts.noCache;
        const seq = opts.seq;
        if (seq !== reqSeq.current) return;
        const offset = (pageNo - 1) * ps;
        const retained = opts.retry ? poolState.clmPageRows : [];

        if (sourceCtrls.current.clm) {
          try { sourceCtrls.current.clm.abort(); } catch (e) {}
        }
        const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        sourceCtrls.current.clm = ctrl;
        const signal = ctrl ? ctrl.signal : undefined;

        setClmLoading(true);
        const prior = poolState.bySource.clm;
        poolState.bySource.clm = {
          status: 'loading', items: retained, error: '', total: poolState.clmTotal, maxPage: poolState.clmMaxPage, ms: null,
          retryFailure: opts.retry && prior?.status === 'error' ? prior : null,
        };
        setPoolTick((t) => t + 1);
        const t0 = Date.now();
        try {
          const data = await fetchHost({
            kw, src: 'clm', md, tp, offset, limit: ps, st, mirrors, noCache, signal,
            timeoutMs: CLM_TIMEOUT_MS,
          });
          if (seq !== reqSeq.current || sourceCtrls.current.clm !== ctrl || (signal && signal.aborted)) return;
          const errText = (data.errors || []).map((e) => friendlyClientErrorMessage(e.message)).filter((v, i, a) => a.indexOf(v) === i).join('；');
          const { items, partialCount, retainedCount } = retryItems(data.results || [], retained, errText, ps);
          poolState.clmPageRows = items;
          if (data.total != null && !(errText && retained.length && !data.total)) {
            poolState.clmTotal = data.total;
            poolState.clmMaxPage = data.maxPage == null ? CLM_MAX_PAGE : data.maxPage;
          }
          poolState.bySource.clm = {
            // 与 fetchSingleSourceIntoPool 一致：带 errors 的单页结果也计为 error（保留已返回的行）。
            status: errText ? 'error' : 'ok',
            items,
            partialCount, retainedCount,
            error: errText,
            total: poolState.clmTotal,
            maxPage: poolState.clmMaxPage,
            ms: Date.now() - t0,
          };
          setCurPage(pageNo);
          setPoolTick((t) => t + 1);
          if (containerRef.current && containerRef.current.scrollTop > 0) {
            try { containerRef.current.scrollTop = 0; } catch (e) {}
          }
        } catch (err) {
          // 被更新的翻页请求取消时保持静默：旧请求不能清空新页、误报已取消，也不能提前关闭 loading。
          if (seq !== reqSeq.current || sourceCtrls.current.clm !== ctrl) return;
          const aborted = (signal && signal.aborted) || (err && err.name === 'AbortError');
          poolState.clmPageRows = retained;
          poolState.bySource.clm = {
            status: aborted ? 'aborted' : 'error',
            items: retained,
            error: aborted ? '已取消' : friendlyClientErrorMessage(err),
            total: poolState.clmTotal,
            maxPage: poolState.clmMaxPage,
            ms: Date.now() - t0,
          };
          setPoolTick((t) => t + 1);
        } finally {
          if (sourceCtrls.current.clm === ctrl) {
            delete sourceCtrls.current.clm;
            if (seq === reqSeq.current) setClmLoading(false);
          }
        }
      };

      // 第一波由 mapLimit 同步启动，后续波次先登记为排队，不能计为上一轮的失败。
      // 仅保存原失败槽，避免取消排队或开始执行后丢失原来的重试入口。
      const queueLaterSources = (ids, retry) => {
        for (const id of ids.slice(CLIENT_CONCURRENCY)) {
          const prior = retry ? poolState.bySource[id] : null;
          poolState.bySource[id] = {
            status: 'loading', queued: true, items: prior?.items || [], retryFailure: prior, error: '',
          };
        }
      };

      // 只收尾本轮任务。用户后来单独发起的重试由自身单源计时器控制。
      const armRoundDeadline = (seq, ids, startedAt) => {
        clearRoundTimer();
        const finish = () => {
          if (seq !== reqSeq.current || roundTimerRef.current !== timer) return;
          clearRoundTimer();
          const keep = new Set();
          ids.forEach((id) => {
            const cur = poolState.bySource[id];
            if (cur?.status === 'loading' && cur.independentRetry) {
              keep.add(id);
              return;
            }
            if (!cur || cur.status === 'loading' || cur.status === 'idle') {
              poolState.bySource[id] = {
                status: 'error',
                items: (cur && cur.items) || [],
                error: cur?.queued ? '排队未发出（整体搜索超时）'
                  : '请求超时（整体搜索超时）' + (cur?.fromQueue ? ' · 排队后发出' : ''),
                total: null,
                maxPage: null,
                ms: Date.now() - startedAt,
              };
            }
          });
          // 独立重试沿用搜索序号。过期任务移除控制器后，回调的身份检查会阻止写回。
          if (!keep.size) reqSeq.current += 1;
          abortAllSources(keep);
          setClmLoading(false);
          setPoolTick((t) => t + 1);
        };
        const timer = setTimeout(finish, ROUND_DEADLINE_MS);
        roundTimerRef.current = timer;
        // 主线程阻塞后，Promise 可能先于计时器恢复；出队、回退和写回前都校验实际截止。
        return () => {
          if (seq !== reqSeq.current || roundTimerRef.current !== timer) return true;
          if (Date.now() - startedAt < ROUND_DEADLINE_MS) return false;
          finish();
          return true;
        };
      };

      const validatedMirrors = clmMirrors === null && !mirrorTouched ? null : cleanMirrors(mirrorDraft);
      const draftChanged = settingsOpen && (validatedMirrors !== clmMirrors || sourceDraft.join(',') !== enabledSources.join(','));
      const canRequest = (config = network) => {
        if (networkRef.current !== config) return false;
        if (config.issue || !config.enabled.length || !config.mirrors) {
          showToast(config.issue || '请先在来源设置中选择并保存来源', 'warn');
          return false;
        }
        if (config === network && draftChanged) {
          showToast('请先保存来源设置或关闭设置放弃修改', 'warn');
          return false;
        }
        return true;
      };

      // 发起新一轮搜索（支持覆盖参数，随时打断旧请求）
      const runSearch = async (kwArg, overrides) => {
        const kw = String(kwArg == null ? query : kwArg).trim();
        if (!kw) { setError('请输入搜索关键词'); return; }
        const config = overrides?.network || network;
        if (!canRequest(config)) return;
        const roundStartedAt = Date.now();
        const useSource = (overrides && overrides.source) || source;
        const useMode = (overrides && overrides.mode) || mode;
        // 手动提交（含同词）、标签和历史使用新默认值。内部切源、重试、翻页和刷新都传 keepDraft。
        const newSearch = !overrides?.keepDraft;
        const useSort = (overrides && overrides.sort) || (newSearch ? sortOnSearch : sort);
        const useType = (overrides && overrides.type) || type;
        const usePageSize = (overrides && overrides.pageSize) || pageSize;
        const useEnabled = config.enabled;
        const useMirrors = config.mirrors;
        const noCache = !!(overrides && overrides.noCache);

        const targetSources = useSource === 'all' ? useEnabled.slice() : [useSource];
        // 目标源包含磁力猫时把它的有效站点排序（time / length）纳入池键：切换排序后
        // 旧窗口不能当作新排序的池复用；单源磁力猫仍每次按窗口重取。
        const nextRawKey = [
          kw, useSource, useMode, targetSources.join(','), useMirrors,
          targetSources.includes('clm') ? clmSiteSortOf(useSort) : '',
        ].join('|');

        // 阶段39（F2）：同一指纹仍在途 → 直接忽略（重复点击 / 重复提交不重启计时、不放大请求）；
        // 改词后的新指纹会继续走下面的取消旧批次 + 启动新批次流程。
        if (roundActiveRef.current && roundKeyRef.current === nextRawKey && !noCache) return;
        // 新提交取代尚未触发的防抖计时器（连续回车只让最后一次生效）。
        clearSubmitTimer();
        // 新搜索：解除流式冻结，立即应用新池（等同用户主动操作）；重试期冻结抑制同时复位。
        streamFreezeRef.current = null;
        suppressFreezeRef.current = false;

        if (newSearch) changeHistory({ kind: 'add', word: kw });
        if (!overrides?.keepDraft) setQuery(kw);
        setActiveQuery(kw);
        setError('');
        switchTab('search');
        setHasSearched(true);
        setSource(useSource);
        setMode(useMode);
        setSort(useSort);
        if (newSearch) setFiltersOpen(!collapseOnSearch);
        setType(useType);
        setPageSize(usePageSize);
        setCurPage(1);

        // 仅单源磁力猫需要服务端分页窗口；其它源全部走「拉取池 + 本地视图」。
        if (useSource === 'clm') {
          abortAllSources();
          reqSeq.current += 1;
          const seq = reqSeq.current;
          roundActiveRef.current = true;
          roundKeyRef.current = nextRawKey;
          poolState.rawKey = nextRawKey;
          poolState.bySource = {};
          poolState.retryOrder = null;
          poolState.clmPageRows = [];
          poolState.clmTotal = null;
          poolState.clmMaxPage = null;
          poolState.fallbackNote = '';
          selectedRecordsRef.current.clear();
          setSelectedKeys(new Set());
          try {
            await fetchClmSinglePage(1, {
              kw, md: useMode, tp: useType, st: useSort, ps: usePageSize,
              mirrors: useMirrors, noCache, seq,
            });
          } finally {
            if (reqSeq.current === seq && roundKeyRef.current === nextRawKey) {
              roundActiveRef.current = false;
              roundKeyRef.current = '';
            }
          }
          return;
        }

        // 若搜索指纹未变且池已有数据（且没有仍处于失败状态的源），直接复用（零网络请求）；
        // 若上一次有源失败，则重新点击搜索会重新拉取失败源。
        const poolReady = poolState.rawKey === nextRawKey
          && targetSources.every((id) => {
            const st = poolState.bySource[id];
            return st && st.status === 'ok';
          });
        if (!noCache && poolReady) {
          setPoolTick((t) => t + 1);
          return;
        }

        abortAllSources();
        setClmLoading(false);
        reqSeq.current += 1;
        const seq = reqSeq.current;
        roundActiveRef.current = true;
        roundKeyRef.current = nextRawKey;
        const runCtrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        runCtrlRef.current = runCtrl;
        const runSignal = runCtrl ? runCtrl.signal : undefined;
        poolState.rawKey = nextRawKey;
        poolState.bySource = {};
        queueLaterSources(targetSources, false);
        poolState.arrivalOrder = [];
        poolState.retryOrder = null;
        poolState.clmPageRows = [];
        poolState.clmTotal = null;
        poolState.clmMaxPage = null;
        poolState.fallbackNote = '';
        selectedRecordsRef.current.clear();
        setSelectedKeys(new Set());
        setPoolTick((t) => t + 1);
        // 整轮总截止从本次提交起算（后续重复回车被去重/防抖，不会重置计时）。
        const roundExpired = armRoundDeadline(seq, targetSources, roundStartedAt);

        // 10 路并发限流逐个拉取，先到先渲染、互不阻塞浏览器连接池。
        try {
          await mapLimit(targetSources, CLIENT_CONCURRENCY, (srcId) =>
            fetchSingleSourceIntoPool(srcId, {
              kw, md: useMode, st: useSort, mirrors: useMirrors, noCache, seq, runSignal, roundExpired,
            }),
            runSignal,
          );
        } finally {
          if (reqSeq.current === seq && runCtrlRef.current === runCtrl) {
            clearRoundTimer();
            runCtrlRef.current = null;
            roundActiveRef.current = false;
            roundKeyRef.current = '';
          }
        }
      };

      // 全部模式下切换排序：仅当磁力猫的有效站点排序（time ↔ length）变化时重取它的
      // 前 120 条窗口（offset=0&limit=120&sort=新排序），其它已加载来源保留、不重复请求；
      // 池键同步指向新排序，之后相同排序再次搜索可复用（零请求）。noCache 沿用现有
      // 排序切换 / runSearch({ sort }) 语义（不强制 nocache；新排序是新的 Host 缓存键）。
      const refreshClmWindowForSort = (nextSort) => {
        if (source !== 'all' || !enabledSources.includes('clm')) return false;
        if (!hasSearched || !canRequest()) return false;
        const kw = activeQuery || query.trim();
        if (!kw) return false;
        if (clmSiteSortOf(nextSort) === clmSiteSortOf(sort)) return false;
        poolState.retryOrder = null;
        poolState.rawKey = [
          kw, 'all', mode, enabledSources.join(','), clmMirrors, clmSiteSortOf(nextSort),
        ].join('|');
        fetchSingleSourceIntoPool('clm', {
          kw, md: mode, st: nextSort, mirrors: clmMirrors, noCache: false, seq: reqSeq.current,
        });
        return true;
      };

      const cancelSearch = () => {
        // 取消：撤销尚未触发的 Enter 防抖提交与整轮总截止计时器，避免取消后又被上一次回车重新启动。
        clearSubmitTimer();
        streamFreezeRef.current = null;
        suppressFreezeRef.current = false;
        abortAllSources();
        reqSeq.current += 1;
        Object.keys(poolState.bySource).forEach((id) => {
          const slot = poolState.bySource[id];
          if (slot?.status !== 'loading') return;
          // 取消重试时恢复这次重试前的失败信息及操作入口，已经完成的源保持现状。
          poolState.bySource[id] = slot.retryFailure
            ? Object.assign({}, slot.retryFailure)
            : Object.assign({}, slot, { status: 'aborted', queued: false, error: '已取消' });
        });
        setClmLoading(false);
        setPoolTick((t) => t + 1);
        showToast('已取消搜索', 'warn');
      };

      const rememberRetryOrder = () => {
        if (source !== 'clm') {
          poolState.retryOrder = new Map(filteredAndSorted.map((row, i) => [retryItemKey(row), i]));
        }
      };
      const retrySource = (srcId) => {
        if (!canRequest()) return;
        if (!stillFailed(srcId) || Object.keys(sourceCtrls.current).length >= CLIENT_CONCURRENCY) return;
        const kw = activeQuery || query.trim();
        if (!kw) return;
        const seq = reqSeq.current;
        rememberRetryOrder();
        if (source !== 'clm' && curPage !== 1) setCurPage(1);
        // 单源重试是用户主动操作：重试进行中不进入流式冻结（结果到达后直接完整展示，统计与卡片一致）。
        suppressFreezeRef.current = true;
        if (source === 'clm' && srcId === 'clm') {
          fetchClmSinglePage(curPage, {
            kw, md: mode, tp: type, st: sort, ps: pageSize,
            mirrors: clmMirrors, noCache: true, seq, retry: true,
          });
          return;
        }
        fetchSingleSourceIntoPool(srcId, {
          kw, md: mode, st: sort, mirrors: clmMirrors, noCache: true, seq, retry: true, independentRetry: true,
        });
      };

      const goHome = () => {
        clearSubmitTimer();
        streamFreezeRef.current = null;
        suppressFreezeRef.current = false;
        abortAllSources();
        reqSeq.current += 1;
        setQuery('');
        setActiveQuery('');
        setError('');
        setHasSearched(false);
        setClmLoading(false);
        resetAllFilters();
        setSource('all');
        setMode('broad');
        selectedRecordsRef.current.clear();
        setSelectedKeys(new Set());
        switchTab('search');
        poolState.rawKey = '';
        poolState.bySource = {};
        poolState.arrivalOrder = [];
        poolState.retryOrder = null;
        poolState.clmPageRows = [];
        poolState.clmTotal = null;
        poolState.clmMaxPage = null;
        poolState.fallbackNote = '';
        setPoolTick((t) => t + 1);
      };

      // ------------------------------------------------------------------
      // 派生视图：rawPool → 合并去重 → 本地类型/二次/快捷过滤 → 排序 → 分页
      // ------------------------------------------------------------------
      const sourceStatuses = useMemo(() => {
        const ids = source === 'all' ? enabledSources : [source];
        return ids.map((id) => {
          const st = poolState.bySource[id] || { status: 'idle', items: [], error: '', total: null, maxPage: null, ms: null };
          return Object.assign({ id, label: SOURCE_LABEL[id] || id }, st);
        });
      }, [poolTick, source, enabledSources]);

      const anyLoading = clmLoading || sourceStatuses.some((s) => s.status === 'loading');
      // 阶段107：多源流式搜索期间固定第 1 页。新来源陆续到达时用户不能离开第一页；
      // 若此前停留在其它页（如搜索完成后重试失败源），立即回到第 1 页，整轮流式读取完成后再解锁翻页。
      // 单源磁力猫是服务端窗口分页，由 clmLoading 禁用按钮，不在此锁内。
      const streamPageLocked = source !== 'clm' && anyLoading;
      // 重试全部结束后清除「重试期冻结抑制」标记（下一轮普通流式搜索可照常冻结当前页）。
      useEffect(() => {
        if (!anyLoading) suppressFreezeRef.current = false;
      }, [anyLoading]);
      useEffect(() => {
        if (streamPageLocked && curPage !== 1) setCurPage(1);
      }, [streamPageLocked, curPage]);

      const mergedPool = useMemo(() => {
        if (source === 'clm') {
          const rows = poolState.clmPageRows || [];
          const ids = groupIdentities(favorites.concat(rows)).slice(favorites.length);
          return rows.map((r, i) => checkedResource(r, ids[i]));
        }
        const all = [];
        if (streamPageLocked) {
          // 阶段107：流式搜索（含失败源重试）期间按来源批次到达顺序追加：
          // 已经展示的批次保持原位，新到批次内部按当前排序整理后整体排在后面，绝不插到旧结果之前。
          const seen = new Set();
          for (const id of (poolState.arrivalOrder || [])) {
            const st = sourceStatuses.find((s) => s.id === id);
            if (!st || !st.items || !st.items.length) continue;
            all.push(...sortList(st.items, sort, sortOrder));
            seen.add(id);
          }
          for (const s of sourceStatuses) {
            if (seen.has(s.id) || !s.items || !s.items.length) continue;
            all.push(...sortList(s.items, sort, sortOrder));
          }
        } else {
          for (const s of sourceStatuses) {
            if (s.items && s.items.length) all.push(...s.items);
          }
        }
        // 新到的混合链接与旧收藏有明确矛盾时，仅隔离新行，原始收藏保持不变。
        return mergeByHash(all, favorites);
      }, [poolTick, source, sourceStatuses, streamPageLocked, sort, sortOrder, favorites]);

      // 阶段39（F4）：status==='error' 现在同时包含「部分结果 + errors」的源（items 仍保留展示）。
      // 「失败」计数、可重试列表与「重试全部失败 (N)」动作统一以 failedSources 为准：
      // N 恒等于点击后实际会重发的源数；已取消（aborted）的源不混入「失败」重试。
      const failedSources = sourceStatuses.filter((s) => s.status === 'error').map((s) => s.id);
      // 同一渲染的按钮可能连续触发。按槽对象核对，旧按钮不能覆盖新请求。
      const failedSlots = new Map(failedSources.map(id => [id, poolState.bySource[id]]));
      const stillFailed = id => failedSlots.has(id) && failedSlots.get(id) === poolState.bySource[id];
      const retrySlotsFull = sourceStatuses.filter(s => s.status === 'loading').length >= CLIENT_CONCURRENCY;
      // 来源状态摘要：已完成 = ok / error / aborted；默认只展示摘要 + 非正常源徽标，正常源折叠。
      const statusTotal = sourceStatuses.length;
      const statusDone = sourceStatuses.filter((s) => s.status === 'ok' || s.status === 'error' || s.status === 'aborted').length;
      const statusOkCount = sourceStatuses.filter((s) => s.status === 'ok').length;
      const statusErrorCount = sourceStatuses.filter((s) => s.status === 'error').length;
      // 其中「已返回部分结果但带 errors」的失败源数量，用于摘要里显式标注「部分失败」。
      const statusPartialCount = sourceStatuses.filter((s) => s.status === 'error' && s.partialCount > 0).length;
      const statusAbortedCount = sourceStatuses.filter((s) => s.status === 'aborted').length;
      const statusQueuedCount = sourceStatuses.filter(s => s.status === 'loading' && s.queued).length;
      const statusRetryCount = sourceStatuses.filter(s => s.status === 'loading' && !s.queued && s.retryFailure).length;
      const visibleStatuses = statusExpanded
        ? sourceStatuses
        : sourceStatuses.filter((s) => s.status !== 'ok' && s.status !== 'idle' && !s.queued);
      const retryFailedSources = () => {
        if (!canRequest()) return;
        // 只重试失败源（error，含部分失败）；标签 (N) 的 N 就是这里的 ids.length。
        const ids = failedSources.slice();
        if (!ids.length) return;
        // 批量重试有自己的截止计时器，不得在原搜索或单源重试仍在途时接管。
        if (anyLoading || roundActiveRef.current || Object.keys(sourceCtrls.current).length || !ids.every(stillFailed)) return;
        const kw = activeQuery || query.trim();
        if (!kw) return;
        const seq = reqSeq.current;
        rememberRetryOrder();
        if (source !== 'clm' && curPage !== 1) setCurPage(1);
        const startedAt = Date.now();
        // 阶段39（F6）：重试视为用户主动操作——清掉旧冻结快照，并在重试进行中抑制流式冻结，
        // 结果到达时直接完整展示（统计与卡片数一致），不因滚动位置只显示前几张卡 + 胶囊。
        streamFreezeRef.current = null;
        suppressFreezeRef.current = true;
        const runCtrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
        runCtrlRef.current = runCtrl;
        const runSignal = runCtrl ? runCtrl.signal : undefined;
        roundActiveRef.current = true;
        roundKeyRef.current = 'retry|' + (poolState.rawKey || '');
        // 一键并发重拉全部失败源（nocache:true），复用与 runSearch 相同的 10 路限流与整轮总截止。
        queueLaterSources(ids, true);
        const roundExpired = armRoundDeadline(seq, ids, startedAt);
        Promise.resolve(mapLimit(ids, CLIENT_CONCURRENCY, (srcId) => {
          if (source === 'clm' && srcId === 'clm') {
            return fetchClmSinglePage(curPage, {
              kw, md: mode, tp: type, st: sort, ps: pageSize, mirrors: clmMirrors, noCache: true, seq, retry: true,
            });
          }
          return fetchSingleSourceIntoPool(srcId, {
            kw, md: mode, st: sort, mirrors: clmMirrors, noCache: true, seq, runSignal, roundExpired, retry: true,
          });
        }, runSignal)).then(() => {
          if (reqSeq.current === seq && runCtrlRef.current === runCtrl) {
            clearRoundTimer();
            runCtrlRef.current = null;
            roundActiveRef.current = false;
            roundKeyRef.current = '';
          }
        });
      };
      const nonIdleSources = sourceStatuses.filter((s) => s.status !== 'idle');
      const allSourcesFailed = hasSearched && !anyLoading && nonIdleSources.length > 0
        && nonIdleSources.every((s) => s.status === 'error')
        && mergedPool.length === 0;
      const allSourcesAborted = hasSearched && !anyLoading && nonIdleSources.length > 0
        && nonIdleSources.every((s) => s.status === 'aborted')
        && mergedPool.length === 0;
      // 用户取消时可能已有部分源先成功返回空结果（ok）或请求失败（error），其余源随后才从 loading
      // 变为 aborted；只要空池里存在被取消的源，就属于用户主动取消，不应误报「没有找到相关资源」。
      // （全部源都 error 的情况由上面的 allSourcesFailed 优先处理。）
      const cancelledEmpty = hasSearched && !anyLoading && mergedPool.length === 0
        && nonIdleSources.some((s) => s.status === 'aborted')
        && nonIdleSources.every((s) => s.status === 'aborted' || s.status === 'ok' || s.status === 'error');
      // 仅当 EZTV 实际参与本次搜索时，正常空结果才补充「只收录最新 100 条」的来源提示。
      const eztvInScope = source === 'eztv' || (source === 'all' && enabledSources.includes('eztv'));

      const filterExpr = useMemo(() => parseFilterExpr(filterText), [filterText]);

      const filteredAndSorted = useMemo(() => {
        let list = mergedPool;
        if (type && type !== 'all') {
          list = list.filter((r) => r.type === type);
        }
        if (filterExpr.pos.length || filterExpr.neg.length) {
          list = list.filter((r) => matchesLocalFilter(r, filterExpr));
        }
        if (sizeRange !== 'all') {
          list = list.filter((r) => matchesSizeRange(r, sizeRange));
        }
        if (timeRange !== 'all') {
          list = list.filter((r) => matchesTimeRange(r, timeRange));
        }
        if (fileType !== 'all') {
          list = list.filter((r) => detectFileType(r) === fileType);
        }
        if (quickFilters.length) {
          const activeFns = QUICK_FILTERS.filter((qf) => !qf.needsGrabbed && quickFilters.indexOf(qf.id) >= 0);
          if (activeFns.length) {
            list = list.filter((r) => activeFns.every((qf) => qf.test(r)));
          }
          if (quickFilters.indexOf('ungrabbed') >= 0) {
            list = list.filter((r) => !grabbedSet.has(itemKey(r)));
          }
        }
        // 阶段107：流式追加期间保持 mergedPool 的到达批次顺序（新结果排在后面），
        // 整轮搜索/重试完成后才按当前排序统一重排最终结果。
        if (streamPageLocked) {
          const order = poolState.retryOrder;
          if (!order?.size) return list;
          const previous = new Array(order.size);
          const appended = [];
          for (const row of list) {
            const index = order.get(retryItemKey(row));
            if (index == null) appended.push(row);
            else previous[index] = row;
          }
          return previous.filter(Boolean).concat(appended);
        }
        if (source === 'clm' && (sort === 'date' || sort === 'size')) {
          // 站点窗口按时间/大小降序返回；升序时对当前页本地排序，避免方向按钮静默无效。
          return sortOrder === 'asc' ? sortList(list, sort, 'asc') : list;
        }
        return sortList(list, sort, sortOrder);
      }, [mergedPool, source, type, filterExpr, sizeRange, timeRange, fileType, quickFilters, grabbedSet, sort, sortOrder, streamPageLocked]);

      const totalCount = useMemo(() => {
        if (source === 'clm') {
          if (poolState.clmTotal != null) return Math.min(poolState.clmTotal, CLM_MAX_TOTAL);
          return filteredAndSorted.length;
        }
        return filteredAndSorted.length;
      }, [source, filteredAndSorted.length, poolTick]);

      const totalPages = Math.max(1, Math.ceil(totalCount / pageSize));
      const safePage = streamPageLocked ? 1 : Math.max(1, Math.min(totalPages, curPage));

      // 最新池派生出的「实时」当页列表；最终展示的 pageItems 见下方流式阅读保护逻辑。
      const livePageItems = useMemo(() => {
        if (source === 'clm') return filteredAndSorted;
        const start = (safePage - 1) * pageSize;
        return filteredAndSorted.slice(start, start + pageSize);
      }, [source, filteredAndSorted, safePage, pageSize]);

      const goPage = (n) => {
        // 阶段107：流式搜索期间固定第 1 页；忽略页码按钮、跳页输入与键盘翻页。
        if (streamPageLocked) return;
        // 翻页是用户主动操作：解除流式冻结，直接应用最新池。
        streamFreezeRef.current = null;
        const next = Math.max(1, Math.min(totalPages, parseInt(n, 10) || 1));
        if (source === 'clm') {
          if (!canRequest()) return;
          fetchClmSinglePage(next, {
            kw: activeQuery || query.trim(), md: mode, tp: type, st: sort, ps: pageSize,
            mirrors: clmMirrors, noCache: false, seq: reqSeq.current,
          });
          return;
        }
        setCurPage(next);
        if (containerRef.current && containerRef.current.scrollTop > 0) {
          try { containerRef.current.scrollTop = 0; } catch (e) {}
        }
      };

      // 横滑组仅浏览焦点，保留原生 Enter / 空格激活，避免经过来源时连续搜索。
      const onStripKeyDown = e => {
        if (e.altKey || e.ctrlKey || e.metaKey || e.shiftKey || isImeComposing(e)) return;
        const buttons = e.currentTarget.children;
        const i = Array.prototype.indexOf.call(buttons, e.target);
        if (i < 0) return;
        let next;
        switch (e.key) {
          case 'ArrowLeft': next = i - 1; break;
          case 'ArrowRight': next = i + 1; break;
          case 'Home': next = 0; break;
          case 'End': next = buttons.length - 1; break;
          default: return;
        }
        e.preventDefault();
        if (buttons[next] && next !== i) buttons[next].focus();
      };
      const onStripFocus = e => {
        const rail = e.currentTarget;
        const btn = e.target;
        const max = rail.scrollWidth - rail.clientWidth;
        if (max <= 1 || rail === btn || !btn.matches(':focus-visible')) return;
        // 仅调整当前行，不滚动宿主页面，也不在指针按下时挪动按钮。
        const bounds = rail.getBoundingClientRect();
        const box = btn.getBoundingClientRect();
        const offset = box.left < bounds.left + 18 ? box.left - bounds.left - 18
          : Math.max(0, box.right - bounds.right + 18);
        if (offset) rail.scrollLeft = Math.max(0, Math.min(max, rail.scrollLeft + offset));
      };

      // ARIA tablist 键盘导航（自动激活）：← / → 循环，Home / End 到首尾，切换后把焦点移到新 Tab。
      const onTabKeyDown = (e, key) => {
        if (!e || ['ArrowLeft', 'ArrowRight', 'Home', 'End'].indexOf(e.key) < 0) return;
        if (e.preventDefault) e.preventDefault();
        const idx = TAB_KEYS.indexOf(key);
        let next = TAB_KEYS[idx];
        if (e.key === 'Home') next = TAB_KEYS[0];
        else if (e.key === 'End') next = TAB_KEYS[TAB_KEYS.length - 1];
        else if (e.key === 'ArrowLeft') next = TAB_KEYS[(idx - 1 + TAB_KEYS.length) % TAB_KEYS.length];
        else if (e.key === 'ArrowRight') next = TAB_KEYS[(idx + 1) % TAB_KEYS.length];
        switchTab(next);
        setConfirmClearFav(false);
        const target = tabRefs.current[next];
        if (target && typeof target.focus === 'function') { try { target.focus(); } catch (err) { /* 忽略 */ } }
      };

      // ------------------------------------------------------------------
      // 流式阅读保护：用户下滚阅读时冻结当前页（保留页号与可见卡片），
      // 新到的来源结果只在后台累积并显示「↑ 有 N 条新结果 · 更新」胶囊。
      // 规则：
      //   • 仅在搜索 Tab、已展示过结果、容器 scrollTop > 80 且「视图签名」未变
      //     （无新搜索/切源/筛选/排序/翻页/清空筛选）且实时当页 key 序列变化时冻结；
      //   • 用户主动操作会改变签名或显式清空冻结，因此立即应用最新池；
      //   • 点击胶囊 / 滚回顶部（render 时 scrollTop <= 80 或滚动监听）都会解除冻结；
      //     阶段39 起整轮搜索（anyLoading→false）结束即自动解除冻结并卸载胶囊，回到最新池；
      //     重试进行中（suppressFreezeRef）不进入冻结，避免重试结果被截成前几张卡；
      //   • 容器不可用（React 桩测试、未挂载）时 scrollTop 视为 0，默认不冻结。
      // ------------------------------------------------------------------
      const streamViewSig = [
        tab, hasSearched, activeQuery, source, mode, sort, sortOrder, type, filterText,
        sizeRange, timeRange, fileType, quickFilters.join(','), pageSize, curPage, viewMode,
        enabledSources.join(','), clmMirrors,
        // grabbedList 只在「未取用」筛选激活时影响结果：复制 / 打开 / 种子 / 批量复制会 markGrabbed，
        // 若无条件纳入签名，冻结阅读时这些操作会被误判为视图变化并解除冻结、原地换卡。
        quickFilters.indexOf('ungrabbed') >= 0 ? grabbedList.join(',') : '',
      ].join('|');
      const scrollerNow = containerRef.current;
      const scrollTopNow = scrollerNow && typeof scrollerNow.scrollTop === 'number' ? scrollerNow.scrollTop : 0;
      // 视图签名变化（新搜索/取消/切源/清空或切换筛选/排序/翻页/切 Tab 等用户主动操作）→ 立即解除冻结。
      // 注意：这里只读 ref、不写 ref；本次生效的冻结快照在提交后的 effect 里落盘，
      // 避免并发渲染写入未提交的快照（React 丢弃该次渲染时 ref 已被污染）。
      let freezeNow = streamFreezeRef.current;
      if (freezeNow && freezeNow.sig !== streamViewSig) freezeNow = null;
      // 用户已滚回顶部 → 自动应用一次最新池，不必点击胶囊。
      if (freezeNow && scrollTopNow <= STREAM_FREEZE_SCROLL_TOP) freezeNow = null;
      // 阶段39（F5）：整轮搜索 / 重试结束后（anyLoading=false）不再保留冻结快照——
      // 没有新来源还会到达，胶囊随之卸载，统计与摘要回到同一份最新池（不再出现
      // 「共 20 条」冻结统计与「已完成 21 源 · 成功 20 · 失败 1」并存）。
      if (freezeNow && !anyLoading) freezeNow = null;
      // 阶段107：取消「冻结当前页 + 点击置顶胶囊」的流式阅读保护。
      // 新结果通过 mergedPool 的到达批次顺序追加在已有结果后面，首卡与页面顶部保持原位，
      // 因此不再需要冻结可见页，也不会出现要求用户点击置顶的提示。
      const streamFreeze = freezeNow;
      let pageItems = livePageItems;
      let viewTotalCount = totalCount;
      let viewTotalPages = totalPages;
      let viewSafePage = safePage;
      let viewMergedLength = mergedPool.length;
      let pendingNewCount = 0;
      if (streamFreeze) {
        pageItems = streamFreeze.items;
        viewTotalCount = streamFreeze.totalCount;
        viewTotalPages = streamFreeze.totalPages;
        viewSafePage = streamFreeze.page;
        viewMergedLength = streamFreeze.mergedLength;
        // 「有 N 条新结果」= 实时筛选/排序后的池里出现、而冻结快照里没有的条目数（按 infoHash key 去重）。
        for (const r of filteredAndSorted) {
          if (!streamFreeze.allKeys.has(itemKey(r))) pendingNewCount += 1;
        }
      }
      // 渲染函数保持纯计算：所有 ref 的落盘都放到提交后的 effect 中（每次渲染都执行）。
      useEffect(() => {
        streamFreezeRef.current = streamFreeze;
        streamInfoRef.current = { totalPages, safePage };
      });
      // 卡片 key 只跟随条目标识（重复条目才追加冲突序号），不再拼接数组下标。
      const pageItemKeys = useMemo(() => stableItemKeys(pageItems), [pageItems]);

      // 批量选择：按 itemKey 索引，跨翻页与流式到达不丢失
      const itemMapByKey = useMemo(() => {
        const m = new Map();
        for (const r of mergedPool) m.set(itemKey(r), r);
        return m;
      }, [mergedPool]);

      const toggleSelect = (r) => {
        if (resourceIdentity(r).conflict) return;
        const k = itemKey(r);
        setSelectedKeys((prev) => {
          const next = new Set(prev);
          if (next.has(k)) {
            next.delete(k);
            selectedRecordsRef.current.delete(k);
          } else {
            next.add(k);
            selectedRecordsRef.current.set(k, r);
          }
          return next;
        });
      };

      const selectableItems = useMemo(() => pageItems.filter(r => !resourceIdentity(r).conflict), [pageItems]);
      const pageKeys = useMemo(() => selectableItems.map(itemKey), [selectableItems]);
      const allPageSelected = pageKeys.length > 0 && pageKeys.every((k) => selectedKeys.has(k));
      const toggleSelectPage = () => {
        setSelectedKeys((prev) => {
          const next = new Set(prev);
          if (allPageSelected) {
            pageKeys.forEach((k) => {
              next.delete(k);
              selectedRecordsRef.current.delete(k);
            });
          } else {
            selectableItems.forEach((r, i) => {
              const k = pageKeys[i];
              next.add(k);
              selectedRecordsRef.current.set(k, r);
            });
          }
          return next;
        });
      };
      const invertSelectPage = () => {
        setSelectedKeys((prev) => {
          const next = new Set(prev);
          const uniquePage = new Map();
          selectableItems.forEach((r, i) => {
            const k = pageKeys[i];
            if (!uniquePage.has(k)) uniquePage.set(k, r);
          });
          uniquePage.forEach((r, k) => {
            if (next.has(k)) {
              next.delete(k);
              selectedRecordsRef.current.delete(k);
            } else {
              next.add(k);
              selectedRecordsRef.current.set(k, r);
            }
          });
          return next;
        });
      };

      const selectedItems = useMemo(() => {
        if (!selectedKeys.size) return [];
        // 流式到达或重试可能把已选的旧行判为冲突，禁止从快照重新取用。
        const sourceId = r => JSON.stringify([r.source || '', r.id || r.title || '']);
        const isolated = mergedPool.filter(r => r.identityConflict);
        const blocked = new Set(isolated.map(sourceId));
        const blockedMixed = new Set(isolated.map(r => blockedPairs.get(r)).filter(Boolean).map(p => p.hash + ':' + p.v2));
        const arr = [];
        selectedKeys.forEach((k) => {
          const item = selectedRecordsRef.current.get(k) || itemMapByKey.get(k);
          if (!item) return;
          const identity = resourceIdentity(item);
          if (identity.conflict || (identity.v2 && blockedMixed.has(identity.hash + ':' + identity.v2))) return;
          if (blocked.size && blocked.has(sourceId(item))) {
            const current = itemMapByKey.get(k);
            if (!current || resourceIdentity(current).v2 !== identity.v2) return;
          }
          arr.push(item);
        });
        return arr;
      }, [selectedKeys, itemMapByKey, mergedPool]);
      useEffect(() => {
        if (selectedItems.length === selectedKeys.size) return;
        const keep = new Set(selectedItems.map(itemKey));
        for (const k of selectedKeys) if (!keep.has(k)) selectedRecordsRef.current.delete(k);
        setSelectedKeys(keep);
      }, [selectedItems, selectedKeys]);

      // 批量栏会随侧栏宽度换行，用实际高度为滚动定位和键盘焦点让位。
      const bulkVisible = tab === 'search' && selectedItems.length > 0;
      useLayoutEffect(() => {
        const root = containerRef.current;
        const win = root?.ownerDocument?.defaultView;
        if (!win || (!bulkVisible && !showBackTop)) return;
        const row = root.querySelector(bulkVisible ? '.bt-p-bulkbar' : '.bt-p-top');
        if (!row) return;
        const measure = () => root.style.setProperty('--bt-float-clear', (row.offsetHeight + 12) + 'px');
        measure();
        const observer = win.ResizeObserver && new win.ResizeObserver(measure);
        observer?.observe(row);
        return () => {
          observer?.disconnect();
          root.style.removeProperty('--bt-float-clear');
        };
      }, [bulkVisible, showBackTop]);
      // 给批量栏和返回顶部按钮留出重试卡片的实际高度，窄窗换行也不遮挡操作。
      useLayoutEffect(() => {
        const root = containerRef.current;
        const win = root?.ownerDocument?.defaultView;
        if (!win || !pendingFavorite) return;
        const row = root.querySelector('.bt-p-fav-retry');
        if (!row) return;
        const measure = () => root.style.setProperty('--bt-retry-clear', (row.offsetHeight + 10) + 'px');
        measure();
        const observer = win.ResizeObserver && new win.ResizeObserver(measure);
        observer?.observe(row);
        return () => {
          observer?.disconnect();
          root.style.removeProperty('--bt-retry-clear');
        };
      }, [pendingFavorite]);

      const selectedTotalBytes = useMemo(() => {
        let sum = 0;
        let hasUnknown = false;
        for (const r of selectedItems) {
          if (typeof r.size === 'number' && isFinite(r.size)) sum += r.size;
          else hasUnknown = true;
        }
        return { sum, hasUnknown };
      }, [selectedItems]);

      const secondaryFilterCount = (filterText.trim() ? 1 : 0) + quickFilters.length + (sizeRange !== 'all' ? 1 : 0) + (timeRange !== 'all' ? 1 : 0) + (fileType !== 'all' ? 1 : 0);
      const hasSecondaryFilters = secondaryFilterCount > 0;
      const resetAllFilters = (opts) => {
        setType('all');
        setFilterText('');
        setQuickFilters([]);
        setSizeRange('all');
        setTimeRange('all');
        setFileType('all');
        if (!(opts && opts.keepPage)) setCurPage(1);
      };
      const emptyFilterChoices = () => {
        const actions = [];
        if (filterText.trim()) actions.push(['text', '关键词 · ' + filterText.trim(), () => setFilterText('')]);
        for (const tag of QUICK_FILTERS) {
          if (quickFilters.includes(tag.id)) actions.push(['quick:' + tag.id, tag.label, () => setQuickFilters(prev => prev.filter(id => id !== tag.id))]);
        }
        for (const [key,value,items,reset] of [
          ['size',sizeRange,SIZE_RANGES,setSizeRange], ['time',timeRange,TIME_RANGES,setTimeRange],
          ['file',fileType,FILE_TYPE_OPTIONS,setFileType]
        ]) {
          const option = items.find(item => item[0] === value);
          if (value !== 'all' && option) actions.push([key, option[1], () => reset('all')]);
        }
        if (!actions.length) return null;
        return h('div', { role: 'group', 'aria-label': '移除单个筛选条件',
          style: { display: 'flex', justifyContent: 'center', gap: 8, flexWrap: 'wrap', marginTop: 12, maxWidth: '100%' } },
          actions.map(([key,label,remove]) => h('button', {
            key, type: 'button', 'aria-label': '移除条件：' + label, title: label,
            onClick: () => {
              remove();
              if (source !== 'clm') setCurPage(1);
              focusAfterCommit([() => filterInputRef.current, () => resultsRef.current, () => searchInputRef.current]);
            },
            style: { display: 'inline-flex', alignItems: 'center', gap: 8, minHeight: 40, maxWidth: '100%',
              padding: '6px 14px', borderRadius: 22, border: '1px solid ' + C.borderStrong,
              background: accentTint(0.09), color: C.text, cursor: 'pointer', fontSize: 12 }
          }, h('span', {style:{whiteSpace:'nowrap',overflow:'hidden',textOverflow:'ellipsis'}},label),
          h('span', {'aria-hidden':true,style:{fontSize:17}},'×'))));
      };
      const clearSecondaryFilters = (opts) => {
        const trigger = opts && opts.trigger;
        const hadNonAllType = type !== 'all';
        const keepClmPage = source === 'clm' && !hadNonAllType;
        resetAllFilters({ keepPage: keepClmPage });
        if (trigger) {
          // “一键清空”按钮清空后仍然存在但变为禁用（不可聚焦）：若它仍可聚焦则回到同一按钮，
          // 否则回退到对应的结果内筛选输入，再退到结果区 / 搜索框，绝不落 body。
          focusAfterCommit([
            () => trigger,
            () => filterInputRef.current,
            () => resultsRef.current,
            () => searchInputRef.current,
          ]);
        }
        if (source === 'clm' && hadNonAllType && (hasSearched || query.trim())) {
          // 视图 / 筛选控件一律以「已执行搜索的关键词」为准，不拿输入框里未回车的草稿词替换当前结果。
          runSearch(activeQuery || query.trim(), { keepDraft: true, type: 'all' });
        }
      };

      // 安全全局快捷键：仅在当前面板可见时响应，绝不劫持 DSH 聊天输入框。
      useEffect(() => {
        if (typeof window === 'undefined' || !window.addEventListener) return;
        const onKeyDown = (e) => {
          if (isImeComposing(e)) return;
          const root = containerRef.current;
          if (!root || !root.isConnected || root.offsetParent === null) return;
          const target = e.target;
          const tag = target && target.tagName ? target.tagName.toUpperCase() : '';
          const isInput = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || (target && target.isContentEditable);
          const isInteractive = isInput || tag === 'BUTTON' || tag === 'A'
            || !!(target && typeof target.closest === 'function' && target.closest('button,a,[role="button"],[role="link"]'));

          if (e.key === '/' && !isInput && !e.ctrlKey && !e.metaKey && !e.altKey) {
            e.preventDefault();
            switchTab('search');
            // 其他页的搜索框还未挂载，收栏状态的输入框还带 inert，先等 React 恢复可交互状态。
            if (tab !== 'search' || barsHidden) focusAfterCommit([() => searchInputRef.current]);
            else if (searchInputRef.current) searchInputRef.current.focus();
            return;
          }
          if (!isInteractive && !settingsOpen && !appearanceOpen && !e.ctrlKey && !e.metaKey && !e.altKey && tab === 'search' && hasSearched && totalPages > 1) {
            if (e.key === 'ArrowLeft' && safePage > 1) {
              e.preventDefault();
              goPage(safePage - 1);
              return;
            }
            if (e.key === 'ArrowRight' && safePage < totalPages) {
              e.preventDefault();
              goPage(safePage + 1);
              return;
            }
          }
          if (e.key === 'Escape') {
            const insideRoot = root.contains(target);
            if (appearanceOpen && (insideRoot || !isInput)) {
              if (resetAppearance) cancelAppearanceReset();
              else closeAppearance();
              return;
            }
            if (settingsOpen && (insideRoot || !isInput)) {
              setSettingsOpen(false);
              // 面板卸载后焦点回到打开它的触发按钮（不因 Esc 关闭而掉到 body）。
              focusAfterCommit([() => settingsButtonRef.current]);
              return;
            }
            if (insideRoot && fileJobRef.current) {
              e.preventDefault();
              cancelTransfer(fileJobRef.current.id);
              return;
            }
            if (insideRoot && importPreviewRef.current) {
              e.preventDefault();
              cancelImportPreview();
              return;
            }
            if (insideRoot && confirmFavRef.current) {
              e.preventDefault();
              cancelClearFavorites();
              return;
            }
            if (insideRoot && clearPrompt) {
              e.preventDefault();
              cancelClearHistory();
              return;
            }
            if (insideRoot) {
              if (anyLoading) { cancelSearch(); return; }
              if (hasSecondaryFilters) clearSecondaryFilters();
              else if (query) setQuery('');
            }
          }
        };
        window.addEventListener('keydown', onKeyDown);
        return () => window.removeEventListener('keydown', onKeyDown);
      }, [settingsOpen, appearanceOpen, resetAppearance, clearPrompt, barsHidden, anyLoading, filterText, quickFilters.length, sizeRange, timeRange, hasSecondaryFilters, query, tab, hasSearched, safePage, totalPages]);

      const stopProbe = () => {
        cancelHealthCheck();
        setHealthLoading(false);
      };
      const resetSourceDraft = config => {
        setSourceDraft(config.enabled);
        setMirrorDraft(config.mirrors || '');
        setMirrorTouched(false);
      };
      // 读回或保存后，在任何新请求之前同步作废旧搜索、重试队列、定时提交与测速的回调。
      const applyNetwork = config => {
        networkRef.current = config;
        clearSubmitTimer();
        reqSeq.current++;
        abortAllSources();
        stopProbe();
        setHealthReport(previous => {
          if (!previous || config.issue) return null;
          const sources = previous.sources.filter(s => config.enabled.includes(s.id)
            && (s.id !== 'clm' || config.mirrors === network.mirrors));
          return { sources, partial:sources.some(s => s.timeout === true) };
        });
        setNetwork(config);
        resetSourceDraft(config);
        setClmLoading(false);
        setHasSearched(false);
        setActiveQuery('');
        setSource('all');
        setError('');
        setCurPage(1);
        streamFreezeRef.current = null;
        selectedRecordsRef.current.clear();
        setSelectedKeys(new Set());
        Object.assign(poolState, {
          rawKey:'', bySource:{}, arrivalOrder:[], retryOrder:null,
          clmPageRows:[], clmTotal:null, clmMaxPage:null, fallbackNote:'',
        });
        setPoolTick(t => t + 1);
      };
      const rereadNetwork = () => {
        if (networkRef.current !== network) return;
        const config = loadNetworkSettings();
        applyNetwork(config);
        showToast(config.issue || '已重新读取来源设置，请重新提交搜索', config.issue ? 'warn' : 'ok');
        focusAfterCommit([() => settingsPanelRef.current, () => settingsButtonRef.current]);
      };
      const healthScope = SOURCE_META.filter(s => enabledSources.includes(s.id));
      const healthStats = healthOverview(healthReport?.sources || [], healthScope);
      const probeGeneration = healthSeqRef.current;
      const probeConfigCurrent = () => {
        if (networkRef.current !== network) return false;
        const current = loadNetworkSettings();
        if (!current.issue && current.mirrors === network.mirrors
          && current.enabled.join(',') === enabledSources.join(',')) return true;
        const issue = '来源设置已变化或无法确认，请重新读取';
        applyNetwork({ enabled:[], mirrors:null, readOnly:true, issue });
        showToast(issue, 'warn');
        return false;
      };
      // 同步门闩挡住同一帧的重复点击。关闭、编辑配置或完成后，旧按钮不能重新提交上轮范围。
      const runHealthCheck = async (force, retryFailed = false) => {
        if (!settingsOpen || healthLoading || healthCtrlRef.current || probeGeneration !== healthSeqRef.current) return;
        const targets = retryFailed ? healthStats.failed.map(row => row.id) : enabledSources;
        if (!canRequest() || !targets.length || !probeConfigCurrent()) return;
        cancelHealthCheck();
        const seq = healthSeqRef.current;
        const ctrl = new AbortController();
        healthCtrlRef.current = ctrl;
        const isCurrent = () => healthSeqRef.current === seq && healthCtrlRef.current === ctrl;
        let timer = null;
        let timedOut = false;
        let onCancel;
        if (!retryFailed) {
          setHealthReport(null);
          setHealthFailedOnly(false);
        }
        if (toast.startsWith('健康检测')) {
          clearTimeout(toastTimerRef.current);
          setToast('');
        }
        setHealthLoading(true);
        try {
          const url = HEALTH_API + '?sources=' + encodeURIComponent(targets.join(','))
            + (targets.includes('clm') ? '&mirrors=' + encodeURIComponent(clmMirrors) : '')
            + (force ? '&force=1' : '');
          // 服务端健康聚合有 25s 总预算；客户端多留 5s 余量，超时后中止请求并用中文提示收尾。
          const timeoutPromise = new Promise((resolve, reject) => {
            // 关闭或替换请求会清除计时器；即使 fetch 忽略 abort 也让旧任务立即结束。
            onCancel = () => reject(ctrl.signal.reason || new Error('已取消'));
            ctrl.signal.addEventListener('abort', onCancel, { once: true });
            timer = setTimeout(() => {
              timedOut = true;
              try { ctrl.abort(); } catch (e) { /* 忽略 */ }
              const err = new Error('health timeout');
              err.name = 'TimeoutError';
              reject(err);
            }, HEALTH_REQUEST_TIMEOUT_MS);
          });
          healthTimerRef.current = timer;
          const work = (async () => {
            const resp = await fetch(url, { headers: { Accept: 'application/json' }, signal: ctrl.signal });
            if (ctrl.signal.aborted) {
              try { Promise.resolve(resp.body?.cancel()).catch(() => {}); } catch { /* 已关闭 */ }
              throw ctrl.signal.reason || new Error('已取消');
            }
            // 阶段 93：HTTP 非 2xx 时优先读取服务端 JSON 里的 error 原因；错误体缺失或不是
            // JSON 再按状态码给中文文案，不再把裸「HTTP 500」或英文解析错误直接展示给用户。
            if (!resp.ok) {
              let serverError = '';
              try {
                const errBody = await resp.json();
                if (errBody && typeof errBody === 'object' && !Array.isArray(errBody) && typeof errBody.error === 'string') {
                  serverError = errBody.error.trim();
                }
              } catch (e) { /* 错误体不是 JSON 时按状态码兜底 */ }
              if (serverError) throw new Error(serverError);
              if (resp.status === 429) throw new Error('服务限流（HTTP 429），请稍后重试');
              if (resp.status === 503 || resp.status === 504) throw new Error('服务暂不可用（HTTP ' + resp.status + '），请稍后重试');
              throw new Error('健康检测请求失败（HTTP ' + resp.status + '）');
            }
            let data;
            try {
              data = await resp.json();
            } catch (e) {
              throw new Error('健康检测响应格式异常（返回的不是有效 JSON）');
            }
            if (ctrl.signal.aborted) throw ctrl.signal.reason || new Error('已取消');
            const checked = parseHealthPayload(data);
            if (!checked) throw new Error('健康检测响应格式异常');
            return checked;
          })();
          // 超时 / 取消之后 work 才拒绝也不能变成未处理拒绝。
          work.catch(() => {});
          // 与定时器 race：即使 fetch 实现不响应 abort，30s 也必定结束 loading。
          const report = await Promise.race([work, timeoutPromise]);
          if (!isCurrent()) return;
          if (!probeConfigCurrent() || report.aborted) return;
          if (report.busy) throw new Error('服务繁忙，请稍后重试');
          const data = mergeHealthReport(retryFailed ? healthReport : null, report, targets);
          setHealthReport(data);
        } catch (err) {
          if (!isCurrent()) return;
          if (timedOut) {
            showToast('健康检测超时（30 秒），请稍后重试', 'error');
          } else if (ctrl.signal.aborted || (err && (err.name === 'AbortError' || err.name === 'TimeoutError'))) {
            // 旧请求 / 主动取消：不弹错误提示，由新请求或关闭弹层接替。
          } else {
            showToast('健康检测失败：' + friendlyClientErrorMessage(err), 'error');
          }
        } finally {
          if (timer !== null) clearTimeout(timer);
          if (onCancel) ctrl.signal.removeEventListener('abort', onCancel);
          if (healthTimerRef.current === timer) healthTimerRef.current = null;
          if (isCurrent()) {
            healthCtrlRef.current = null;
            if (retryFailed) revealHealthRef.current = true;
            setHealthLoading(false);
          }
        }
      };

      const saveSettings = () => {
        if (networkRef.current !== network) return;
        if (network.readOnly) return showToast(network.issue, 'warn');
        if (!sourceDraft.length) return showToast('请至少选择一个来源', 'warn');
        if (!validatedMirrors) return showToast('磁力猫镜像无效，请修正或恢复默认镜像', 'warn');
        const state = storeNetworkSettings(network, sourceDraft, validatedMirrors);
        if (state === 'unverified') {
          const issue = '来源设置已变化或无法确认，请重新读取';
          applyNetwork({ enabled:[], mirrors:null, readOnly:true, issue });
          showToast(issue, 'error');
          return;
        }
        if (state !== 'saved') {
          showToast('保存设置失败：本地存储不可用或空间已满', 'error');
          return;
        }
        const config = { enabled:sourceDraft, mirrors:validatedMirrors, issue:'' };
        const rerun = !network.issue && hasSearched && (activeQuery || query.trim());
        applyNetwork(config);
        setSettingsOpen(false);
        focusAfterCommit([() => settingsButtonRef.current]);
        showToast('源设置已保存');
        if (rerun) {
          runSearch(rerun, { keepDraft:true, network:config, source:sourceDraft.includes(source) ? source : 'all' });
        }
      };
      const chooseSources = ids => {
        clearSubmitTimer();
        stopProbe();
        setSourceDraft(ids);
      };
      const changeMirrorDraft = value => {
        clearSubmitTimer();
        stopProbe();
        setMirrorTouched(true);
        setMirrorDraft(value);
      };
      const toggleEnabledSource = id => {
        const exists = sourceDraft.includes(id);
        if (exists && sourceDraft.length === 1) return showToast('至少保留一个启用的数据源', 'warn');
        chooseSources(exists ? sourceDraft.filter(x => x !== id) : sourceDraft.concat(id));
      };

      // ------------------------------------------------------------------
      // 高亮关键词列表（搜索页高亮搜索词+正向筛选词；收藏页只高亮收藏搜索词）
      // ------------------------------------------------------------------
      const searchHighlightTokens = useMemo(() => {
        const base = String(activeQuery || query || '').trim().split(/\s+/).filter(Boolean);
        return base.concat(filterExpr.pos);
      }, [activeQuery, query, filterExpr]);

      const favHighlightTokens = useMemo(
        () => String(favFilter || '').trim().split(/\s+/).filter(Boolean),
        [favFilter],
      );

      // ------------------------------------------------------------------
      // 渲染子组件：Chip、结果卡片 / 紧凑行、分页条、源设置弹层
      // ------------------------------------------------------------------
      const chip = (label, active, onClick, opts) => {
        const o = opts || {};
        return h('button', {
          key: o.key || label,
          type: 'button',
          className: 'bt-p-chip',
          onClick,
          title: o.title,
          'aria-pressed': active ? 'true' : 'false',
          style: {
            display: 'inline-flex', alignItems: 'center', gap: 5,
            flex: 'none',
            padding: o.compact ? '3px 9px' : '4px 10px', borderRadius: 999, fontSize: o.compact ? 11.5 : 12,
            cursor: 'pointer', whiteSpace: 'nowrap', lineHeight: '18px',
            // 浅底部品牌色：选中态不再整块实心蓝，只有主 CTA 使用实心品牌色。
            border: '1px solid ' + (active ? accentTint(0.45) : C.border),
            background: active ? accentTint(0.12) : C.layer,
            color: active ? C.brand : C.text,
            fontWeight: active ? 600 : 400,
          },
        },
          o.dotColor && h('span', {
            style: { width: 6, height: 6, borderRadius: 3, background: o.dotColor, display: 'inline-block', flexShrink: 0 },
          }),
          label
        );
      };

      const statusDotForSource = (id) => {
        if (!hasSearched) return null;
        if (id === 'all') {
          if (anyLoading) return C.warn;
          const okAny = sourceStatuses.some((s) => s.status === 'ok');
          return okAny ? C.ok : (sourceStatuses.some((s) => s.status === 'error') ? C.err : null);
        }
        const st = poolState.bySource[id];
        if (!st || st.status === 'idle') return null;
        if (st.status === 'loading') return C.warn;
        if (st.status === 'ok') return C.ok;
        if (st.status === 'error') return C.err;
        return null;
      };

      const renderItem = (r, key, opts) => {
        const o = opts || {};
        const identity = resourceIdentity(r);
        const selectable = !!o.selectable && !identity.conflict;
        const hlTokens = o.hlTokens || [];
        // 收藏列表按批渲染，卡片可选开启屏外跳过绘制；必须带 containIntrinsicSize 占位，
        // 避免无高度占位造成的滚动条抖动（搜索结果卡片不启用，保持原样）。
        const offscreenStyle = o.offscreenSkip
          ? { contentVisibility: 'auto', containIntrinsicSize: o.grid ? 'auto 230px' : 'auto 110px' }
          : null;
        const rk = itemKey(r);
        const fav = favKeySet.has(rk);
        const checked = selectable && selectedKeys.has(rk);
        const copied = copiedKey === ('copy:' + rk);
        const hashCopied = copiedKey === ('hash:' + rk);
        const titleCopied = copiedKey === ('title:' + rk);
        const isGrabbed = !identity.conflict && grabbedSet.has(rk);
        const srcColor = sourceTone(r.source);
        const titleNodes = highlightTitle(r.title, hlTokens);
        const mag = magnetForItem(r, identity);
        // Hash 按钮统一使用规范化后的 40 位小写 hex（兼容 Base32 / urn:btih: 前缀 / 大写 hex，
        // 以及 infoHash 缺失但 magnet 的 xt 合法的条目）；没有合法哈希时不显示按钮。
        const displayHash = identity.hash;
        const hashBadge = identity.conflict ? h('span', {
          title: '同一条目提供了不一致的资源标识，已停用链接和新增收藏',
          style: { fontSize: 12, padding: '1px 5px', borderRadius: 5, color: C.errText, background: C.layer2, fontWeight: 600 },
        }, '资源标识冲突') : !identity.magnet && mag && h('span', {
          title: '该结果仅提供 InfoHash，磁力链接由插件按 Android 同款规则自动补全',
          style: {
            fontSize: 10.5, padding: '1px 5px', borderRadius: 5, color: C.muted,
            background: C.layer2, border: '1px solid ' + C.border, fontWeight: 500,
          },
        }, '由 InfoHash 生成');
        const outMag = enrichMagnet(mag, appendTrackers);
        const tor = !identity.conflict && safeHttp(r.torrent);
        const href = !identity.conflict && safeHttp(r.href);
        const specTags = extractSpecTags(r.title);
        const ghostBtn = {
          padding: o.grid ? '4px 5px' : '3px 10px', borderRadius: 7, border: '1px solid ' + C.border,
          background: C.layer2, cursor: 'pointer', fontSize: 11.5, color: C.text,
          textDecoration: 'none', display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
          lineHeight: '18px', boxSizing: 'border-box', whiteSpace: 'nowrap', flex: 'none',
        };
        // 复制类按钮固定最小宽度：在「复制…」与「✓ 已复制」之间切换时不挤压相邻按钮、不换行。
        const copyBtn = (w, extra) => Object.assign({}, ghostBtn, { minWidth: o.grid ? 62 : w }, extra || {});
        const favoriteButton = (!identity.conflict || (tab === 'favorites' && fav)) && h('button', {
          type: 'button',
          ref: (el) => { if (el) favStarRefs.current.set(rk, el); else favStarRefs.current.delete(rk); },
          onClick: (e) => toggleFavorite(r, { trigger: e && e.currentTarget }),
          title: favoritesBlocked ? '收藏只读，请到收藏页重新读取' : fav ? '取消收藏' : '收藏',
          'aria-disabled': favoritesBlocked || undefined,
          'aria-label': fav ? '取消收藏该资源' : '收藏该资源',
          'aria-pressed': fav ? 'true' : 'false',
          className: o.compact ? 'bt-p-btn bt-p-hit' : 'bt-p-hit',
          style: { background: 'none', border: 'none', cursor: 'pointer', fontSize: o.compact ? 16 : 18,
            padding: 0, color: fav ? C.starGlyph : C.muted },
        }, fav ? '★' : '☆');

        // 紧凑列表视图（单条约 2 行，适合窄侧栏快速扫片）
        if (o.compact) {
          return h('div', {
            key,
            className: 'bt-p-card' + (checked ? ' bt-p-selected' : ''),
            'data-selected': checked ? 'true' : 'false',
            style: Object.assign({
              display: o.grid ? 'grid' : 'flex', alignItems: o.grid ? 'start' : 'center',
              gridTemplateColumns: o.grid ? (selectable ? 'auto minmax(0,1fr)' : 'minmax(0,1fr)') : undefined,
              gridTemplateRows: o.grid ? '1fr auto' : undefined, flexWrap: 'wrap',
              gap: 8, rowGap: 6, padding: '7px 10px', marginBottom: o.grid ? 0 : 6,
              borderRadius: 9, borderLeft: '2px solid ' + srcColor,
            }, offscreenStyle),
          },
            selectable && h('input', {
              type: 'checkbox', checked, onChange: () => toggleSelect(r),
              'aria-label': '选择该资源',
              style: { cursor: 'pointer', margin: o.grid ? '3px 0 0' : 0, flexShrink: 0 },
            }),
            // 给标题留出一段可读宽度。操作区放不下时整组换到下一行，避免把标题挤成几个字。
            h('div', { style: { flex: '1 1 min(14rem, calc(100% - 30px))', minWidth: 0 } },
              h('div', {
                className: 'bt-p-item-title',
                style: {
                  fontWeight: 600, fontSize: 12.5, lineHeight: 1.4, color: C.text,
                  display: '-webkit-box', WebkitLineClamp: o.grid ? 3 : 2, WebkitBoxOrient: 'vertical',
                  overflow: 'hidden', overflowWrap: 'anywhere', whiteSpace: 'normal',
                  opacity: isGrabbed ? 0.72 : 1,
                },
                title: r.title,
              },
                href
                  ? h('a', { href, target: '_blank', rel: 'noopener', style: { color: 'inherit', textDecoration: 'none' } }, titleNodes)
                  : titleNodes
              ),
            h('div', { style: { display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 6, marginTop: 3, fontSize: 11, color: C.muted } },
                ...sourceBadges(r),
                isGrabbed && h('span', { style: { fontSize: 10.5, padding: '1px 5px', borderRadius: 5, color: C.okText, background: tint('#16a34a', 0.12), fontWeight: 500 } }, '✓ 已取'),
                hashBadge,
                r.size != null && h('span', { style: { fontWeight: 600, color: C.text } }, fmtSize(r.size)),
                seederBadge(r),
                r.createdAt && h('span', {}, fmtDate(r.createdAt)),
                r.publisher && h('span', { style: { maxWidth: 140, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' } }, r.publisher)
              )
            ),
            h('div', { className: 'bt-p-actions', style: {
              display: 'flex', flexWrap: 'wrap', alignItems: 'center',
              justifyContent: o.grid ? 'flex-start' : 'flex-end', gap: 4, rowGap: 4, flexShrink: 1,
              gridColumn: o.grid ? '1 / -1' : undefined, minWidth: 0, maxWidth: '100%', marginLeft: o.grid ? 0 : 'auto',
            } },
              h('button', {
                className: 'bt-p-btn',
                type: 'button',
                onClick: () => handleCopy(r.title, 'title:' + rk, '已复制标题'),
                title: '复制标题',
                style: copyBtn(68, titleCopied ? { borderColor: C.brand, color: C.brand, background: accentTint(0.1) } : {}),
              }, titleCopied ? '✓ 已复制' : '复制标题'),
              mag && h('button', {
                className: 'bt-p-btn',
                type: 'button',
                onClick: (e) => { const trigger = e && e.currentTarget; handleCopy(outMag, 'copy:' + rk, undefined, () => markGrabbed([r], { trigger })); },
                title: '复制磁力链接',
                style: copyBtn(68, copied ? { borderColor: C.brand, color: C.brand, background: accentTint(0.1) } : {}),
              }, copied ? '✓ 已复制' : '复制'),
              mag && h('a', {
                className: 'bt-p-btn',
                href: outMag, title: '交给默认 BT 客户端',
                onClick: () => markGrabbed([r]),
                style: { display: 'inline-flex', alignItems: 'center', justifyContent: 'center', padding: '3px 8px', borderRadius: 7, background: accentTint(0.1), color: C.brand, border: '1px solid ' + accentTint(0.35), textDecoration: 'none', fontSize: 11.5, lineHeight: '18px', boxSizing: 'border-box', flex: 'none' },
              }, '磁力'),
              tor && h('a', { className: 'bt-p-btn', href: tor, target: '_blank', rel: 'noopener', title: '下载 .torrent 种子', onClick: () => markGrabbed([r]), style: ghostBtn }, '种子'),
              displayHash && h('button', {
                type: 'button',
                className: 'bt-p-btn',
                title: '点击复制完整 40 位 InfoHash',
                onClick: () => handleCopy(displayHash, 'hash:' + rk, '已复制 InfoHash: ' + displayHash.slice(0, 8) + '…'),
                style: ghostBtn,
              }, copiedKey === 'hash:' + rk ? '✓ Hash' : 'Hash'),
              favoriteButton
            )
          );
        }

        // 标准卡片视图
        return h('div', {
          key,
          className: 'bt-p-card' + (checked ? ' bt-p-selected' : ''),
          'data-selected': checked ? 'true' : 'false',
          style: Object.assign({
            position: 'relative', padding: o.grid ? '10px 9px' : '12px 13px', marginBottom: o.grid ? 0 : 9, borderRadius: 11,
            display: o.grid ? 'flex' : undefined, flexDirection: o.grid ? 'column' : undefined,
            borderLeft: '2px solid ' + srcColor,
          }, offscreenStyle),
        },
          h('div', { style: { display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 8 } },
            selectable && h('input', {
              type: 'checkbox', checked, onChange: () => toggleSelect(r),
              'aria-label': '选择该资源',
              style: { cursor: 'pointer', marginTop: 3, flexShrink: 0 },
            }),
            h('div', {
              className: 'bt-p-item-title',
              title: r.title,
              style: {
                flex: 1, minWidth: 0, fontWeight: 600, fontSize: 13.5, lineHeight: 1.48, color: C.text,
                opacity: isGrabbed ? 0.72 : 1, overflowWrap: 'anywhere',
                display: '-webkit-box', WebkitLineClamp: o.grid ? 3 : 2, WebkitBoxOrient: 'vertical', overflow: 'hidden',
              },
            },
              href
                ? h('a', { href, target: '_blank', rel: 'noopener', title: r.title, style: { color: 'inherit', textDecoration: 'none' } }, titleNodes)
                : titleNodes
            ),
            !o.grid && favoriteButton
          ),
          h('div', { style: { display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 6, marginTop: 7, fontSize: 12, color: C.muted } },
            pill(r.type || '其他', typeTone(r.type)),
            ...sourceBadges(r),
            isGrabbed && h('span', { style: { fontSize: 10.5, padding: '1px 5px', borderRadius: 5, color: C.okText, background: tint('#16a34a', 0.12), fontWeight: 500 } }, '✓ 已取'),
            hashBadge,
            seederBadge(r),
            r.size != null && h('span', { style: { fontWeight: 600, color: C.text } }, fmtSize(r.size)),
            r.createdAt && h('span', {}, fmtDate(r.createdAt)),
            r.fileCount != null && h('span', {}, r.fileCount + ' 个文件'),
            r.format && h('span', {}, r.format),
            specTags.map((tag) => h('button', {
              key: 'st-' + tag,
              type: 'button',
              title: '点击筛选 ' + tag + '，Shift/Alt+点击排除',
              onClick: (e) => toggleFilterToken(tag, e.shiftKey || e.altKey),
              style: {
                background: C.layer2, border: '1px solid ' + C.border, color: C.muted,
                fontSize: 10.5, padding: '1px 6px', borderRadius: 5, cursor: 'pointer', lineHeight: '15px',
                // 规格微标签保持视觉紧凑，但可点击热区至少 24px 高。
                minHeight: 24, display: 'inline-flex', alignItems: 'center',
              },
            }, tag))
          ),
          r.publisher && h('div', { style: { fontSize: 11.5, color: C.muted, marginTop: 5 } },
            '发布者：',
            h('button', {
              type: 'button',
              title: '点击按该发布者筛选，Shift/Alt+点击排除',
              onClick: (e) => toggleFilterToken(r.publisher, e.shiftKey || e.altKey),
              style: {
                background: 'none', border: 'none', padding: 0, cursor: 'pointer',
                color: C.muted, fontSize: 11.5, textDecoration: 'underline',
                minHeight: 24, display: 'inline-flex', alignItems: 'center', maxWidth: '100%', overflowWrap: 'anywhere', whiteSpace: 'normal',
              },
            }, r.publisher)
          ),
          h('div', { className: 'bt-p-actions', style: {
            display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: o.grid ? 5 : 7, rowGap: 6,
            marginTop: o.grid ? 'auto' : 9, paddingTop: o.grid ? 9 : undefined,
          } },
            h('button', {
              className: 'bt-p-btn',
              type: 'button',
              onClick: () => handleCopy(r.title, 'title:' + rk, '已复制标题'),
              title: '复制标题',
              style: copyBtn(76, titleCopied ? { borderColor: C.brand, color: C.brand, background: accentTint(0.1), fontWeight: 600 } : {}),
            }, titleCopied ? '✓ 已复制' : '复制标题'),
            mag && h('a', {
              className: 'bt-p-btn',
              href: outMag, title: '交给系统默认下载器（qBittorrent / 迅雷 / BitComet）',
              onClick: () => markGrabbed([r]),
              style: { display: 'inline-flex', alignItems: 'center', justifyContent: 'center', padding: o.grid ? '4px 5px' : '3px 13px', borderRadius: 7, background: accentTint(0.1), color: C.brand, border: '1px solid ' + accentTint(0.35), textDecoration: 'none', fontSize: 12, fontWeight: 600, lineHeight: '19px', boxSizing: 'border-box', whiteSpace: 'nowrap', flex: 'none' },
            }, '磁力链接'),
            mag && h('button', {
              className: 'bt-p-btn',
              type: 'button',
              onClick: (e) => { const trigger = e && e.currentTarget; handleCopy(outMag, 'copy:' + rk, undefined, () => markGrabbed([r], { trigger })); },
              title: '复制磁力链接',
              style: copyBtn(76, copied ? { borderColor: C.brand, color: C.brand, background: accentTint(0.1), fontWeight: 600 } : {}),
            }, copied ? '✓ 已复制' : '复制磁力'),
            tor && h('a', { className: 'bt-p-btn', href: tor, target: '_blank', rel: 'noopener', title: '下载 .torrent 文件', onClick: () => markGrabbed([r]), style: ghostBtn }, '种子 (.torrent)'),
            href && h('a', { className: 'bt-p-btn', href, target: '_blank', rel: 'noopener', style: ghostBtn }, '详情页'),
            displayHash && h('button', {
              type: 'button',
              className: 'bt-p-btn',
              title: '点击复制完整 40 位 InfoHash',
              onClick: () => handleCopy(displayHash, 'hash:' + rk, '已复制 InfoHash: ' + displayHash.slice(0, 8) + '…'),
              style: {
                padding: '3px 8px', borderRadius: 7, fontSize: 11, lineHeight: '19px',
                fontFamily: 'ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace',
                cursor: 'pointer', display: 'inline-flex', alignItems: 'center',
                border: '1px solid ' + (hashCopied ? C.brand : C.border),
                background: hashCopied ? accentTint(0.1) : C.layer2,
                color: hashCopied ? C.brand : C.muted,
              },
            }, hashCopied ? '✓ Hash' : ('#' + displayHash.slice(0, 8))),
            o.grid && favoriteButton
          )
        );
      };

      const renderPager = () => {
        if (!hasSearched || viewTotalPages <= 1) return null;
        const nums = [];
        const push = (v) => { if (nums[nums.length - 1] !== v) nums.push(v); };
        push(1);
        for (let p = viewSafePage - 2; p <= viewSafePage + 2; p += 1) {
          if (p > 1 && p < viewTotalPages) push(p);
        }
        if (viewTotalPages > 1) push(viewTotalPages);
        const buttons = [];
        for (let i = 0; i < nums.length; i += 1) {
          if (i > 0 && nums[i] - nums[i - 1] > 1) {
            buttons.push(h('span', { key: 'gap-' + i, style: { color: C.muted, fontSize: 12, padding: '0 2px' } }, '…'));
          }
          const cur = nums[i] === viewSafePage;
          buttons.push(h('button', {
            key: 'pg-' + nums[i],
            type: 'button',
            onClick: () => goPage(nums[i]),
            disabled: clmLoading || streamPageLocked,
            'aria-current': cur ? 'page' : undefined,
            style: {
              minWidth: 30, padding: '5px 9px', borderRadius: 7, fontSize: 12,
              cursor: (clmLoading || streamPageLocked) ? 'default' : 'pointer',
              border: '1px solid ' + (cur ? accentTint(0.45) : C.border),
              background: cur ? accentTint(0.12) : C.layer,
              color: cur ? C.brand : C.text,
              fontWeight: cur ? 600 : 400,
              opacity: (clmLoading || streamPageLocked) ? 0.5 : 1,
            },
          }, String(nums[i])));
        }
        const navBtn = (label, page, disabled) => h('button', {
          type: 'button',
          onClick: () => goPage(page),
          disabled: !!(disabled || streamPageLocked),
          style: {
            padding: '5px 10px', borderRadius: 7, fontSize: 12,
            cursor: (disabled || streamPageLocked) ? 'default' : 'pointer',
            border: '1px solid ' + C.border, background: C.layer, color: C.text,
            opacity: (disabled || streamPageLocked) ? 0.45 : 1,
          },
        }, label);
        return h('div', {
          className: 'bt-p-pager',
          role: 'navigation',
          'aria-label': '结果分页',
        },
          navBtn('« 上一页', viewSafePage - 1, viewSafePage <= 1 || clmLoading),
          buttons,
          navBtn('下一页 »', viewSafePage + 1, viewSafePage >= viewTotalPages || clmLoading),
          h('span', { style: { fontSize: 12, color: C.muted, marginLeft: 6 } },
            '跳至 ',
            h('input', {
              type: 'number', min: 1, max: viewTotalPages, placeholder: String(viewSafePage),
              'aria-label': '跳转到指定页码',
              disabled: streamPageLocked,
              onKeyDown: (e) => { if (e.key === 'Enter' && !isImeComposing(e)) { const n = parseInt(e.target.value, 10); if (n >= 1) goPage(n); } },
              style: { width: 52, padding: '4px 6px', border: '1px solid ' + C.borderStrong, borderRadius: 7, fontSize: 12, textAlign: 'center', background: C.layer, color: C.text },
            }),
            ' 页'
          )
        );
      };

      const activeExtraFiltersCount = (type !== 'all' ? 1 : 0) + (mode !== 'broad' ? 1 : 0) + (pageSize !== DEFAULT_PAGE_SIZE ? 1 : 0) + (sizeRange !== 'all' ? 1 : 0) + (timeRange !== 'all' ? 1 : 0);

      const fromIdx = pageItems.length ? (viewSafePage - 1) * pageSize + 1 : 0;
      const toIdx = fromIdx ? fromIdx + pageItems.length - 1 : 0;
      const hasClmLocalFilter = !!(type && type !== 'all') || !!(filterExpr.pos.length || filterExpr.neg.length || quickFilters.length || sizeRange !== 'all' || timeRange !== 'all' || fileType !== 'all');
      let statsText;
      if (source === 'clm' && hasClmLocalFilter) {
        // 磁力猫筛选按当前站点页生效，统计如实显示「本页匹配」并保留站点总数。
        statsText = '本页匹配 ' + filteredAndSorted.length + ' 条 · 第 ' + viewSafePage + '/' + viewTotalPages + ' 页';
        if (poolState.clmTotal != null) statsText += ' · 站点共 ' + poolState.clmTotal + ' 条';
      } else {
        // 冻结期间统计行跟随被冻结的当页视图，避免「显示旧卡片却写新总数/新页数」。
        statsText = '共 ' + viewTotalCount + ' 条';
        if (source !== 'clm' && viewTotalCount !== viewMergedLength) {
          statsText += '（原始池 ' + viewMergedLength + ' 条）';
        }
        if (fromIdx) statsText += ' · 第 ' + fromIdx + '–' + toIdx + ' 条 · 第 ' + viewSafePage + '/' + viewTotalPages + ' 页';
        if (source === 'clm' && poolState.clmTotal != null) {
          statsText += '（磁力猫共匹配 ' + poolState.clmTotal + ' 条，上限 ' + CLM_MAX_TOTAL + ' 条）';
        }
      }
      if (source === 'clm' && ((sort === 'seeders' || sort === 'name') || ((sort === 'date' || sort === 'size') && sortOrder === 'asc'))) {
        statsText += ' · 排序仅在当前页生效';
      }
      if (source === 'all' && enabledSources.includes('clm')) {
        // 「全部」模式只并入磁力猫按当前站点排序（时间 / 大小）的前 120 条，统计行如实披露。
        statsText += ' · 磁力猫仅并入前 ' + CLM_ALL_LIMIT + ' 条（按当前'
          + (sort === 'size' ? '大小' : '时间') + '排序）';
      }

      // 从「源设置」仍能直接调节，两个入口只挂载一份控件，避免旧值覆盖滑杆草稿。
      const appearanceSwitch = (label, enabled, handler, descriptionId, description) => h('button', {
        type: 'button', role: 'switch', className: 'bt-p-look-switch',
        ref: descriptionId === 'bt-glass-description' ? glassSwitchRef : undefined,
        'aria-label': label, 'aria-checked': enabled ? 'true' : 'false',
        'aria-describedby': descriptionId, onClick: handler,
      },
        h('span', { style: { minWidth: 0 } },
          h('strong', null, label),
          h('span', {
            id: descriptionId, className: 'bt-p-look-description',
            ref: descriptionId === 'bt-frost-description' ? frostLabelRef : undefined,
          }, description)
        ),
        h('span', { className: 'bt-p-frost-track', 'aria-hidden': 'true' })
      );
      const frostControls = glassEnabled && h('div', { className: 'bt-p-frost', role: 'group', 'aria-label': '底栏外观' },
        appearanceSwitch('底栏磨砂', frostEnabled, toggleFrost, 'bt-frost-description',
          frostEnabled ? '磨砂强度 ' + frostRef.current.strength + '%' : '已关闭，保留上次设置的强度'),
        frostEnabled && h('input', {
          ref: frostRangeRef, type: 'range', min: 1, max: 100, step: 1, defaultValue: frostRef.current.strength,
          'aria-label': '磨砂强度', 'aria-valuetext': frostRef.current.strength + '%',
          onPointerDown: e => { try { e.currentTarget.setPointerCapture(e.pointerId); } catch (_) { /* 旧宿主 */ } },
          onInput: previewFrost, onPointerUp: commitFrost, onLostPointerCapture: commitFrost,
          onPointerCancel: commitFrost, onKeyUp: commitFrost, onBlur: commitFrost,
        }),
        frostEnabled && appearanceOpen && h('div', {
          className: 'bt-p-look-options', role: 'group', 'aria-label': '磨砂快选', ref: presetGroupRef,
        }, FROST_PRESETS.map(([strength, label]) => h('button', {
          key: strength, type: 'button', 'data-strength': strength,
          'aria-pressed': frostRef.current.strength === strength,
          onClick: () => {
            setFrostPreview(strength, frostRangeRef.current);
            commitFrost();
          },
        }, label + ' ' + strength + '%')))
      );
      const effectiveColumns = page => page.mode === 'grid' ? Math.min(page.columns, fittingColumns) : 1;
      const layoutSummary = page => page.mode === 'grid' ? '网格 ' + page.columns + ' 列' : '列表';
      const fitMessage = page => page.mode === 'grid' && page.columns > fittingColumns
        ? '已选 ' + page.columns + ' 列，当前宽度和字号下显示 ' + fittingColumns + ' 列'
        : '';
      const layoutControls = id => {
        const page = pageLayouts[id];
        const keys = PAGE_LAYOUTS[id];
        const option = (field, value, title) => h('button', {
          key: value, type: 'button', 'aria-pressed': page[field] === value,
          'aria-label': keys.label + '：' + title,
          onClick: () => {
            if (page[field] === value) return;
            setPageLayouts(prev => ({ ...prev, [id]: { ...prev[id], [field]: value } }));
            if (!saveStr(keys[field], value)) {
              showToast(keys.label + (field === 'mode' ? '布局' : '列数') + '未保存，仅本次生效', 'error');
            }
          },
        }, title);
        return h('div', { key: id, className: 'bt-p-layout-page', 'data-layout-page': id },
          h('strong', null, keys.label),
          h('div', { className: 'bt-p-look-options', role: 'group', 'aria-label': keys.label + '布局' },
            option('mode', 'list', '列表'), option('mode', 'grid', '网格')),
          page.mode === 'grid' && h('div', {
            className: 'bt-p-look-options bt-p-layout-count', role: 'group', 'aria-label': keys.label + '网格列数',
          }, [2, 3, 4, 5].map(n => option('columns', n, n + ' 列'))),
          h('span', { className: 'bt-p-look-description', role: 'status' }, fitMessage(page))
        );
      };
      const renderItems = (id, cards) => {
        if (!cards.length) return null;
        const page = pageLayouts[id];
        const cols = effectiveColumns(page);
        const notice = fitMessage(page);
        return h('div', { className: 'bt-p-collection' },
          notice && h('div', { className: 'bt-p-layout-note' }, notice),
          h('div', {
            className: 'bt-p-items', 'data-page': id, 'data-layout': page.mode, 'data-columns': cols,
            style: page.mode === 'grid' ? {
              display: 'grid', gridTemplateColumns: 'repeat(' + cols + ',minmax(0,1fr))', gap: ITEM_GAP,
            } : undefined,
          }, cards)
        );
      };
      const saveBrowsing = (key, value, label) => {
        if (!saveStr(key, value)) showToast(label + '未保存，仅本次生效', 'error');
      };
      const browsingCard = appearanceOpen && h('div', { className: 'bt-p-look-card bt-p-layout' },
        h('button', {
          type: 'button', id: 'bt-browse-trigger', 'aria-expanded': browseOpen,
          'aria-controls': browseOpen ? 'bt-browse-panel' : undefined, 'aria-describedby': 'bt-browse-summary',
          onClick: () => setBrowseOpen(open => !open),
        }, '浏览习惯'),
        h('span', { id: 'bt-browse-summary', className: 'bt-p-look-description' },
          (autoHideBars ? '自动收栏' : '常显底栏') + ' · ' +
          (collapseOnSearch ? '折叠筛选' : '展开筛选') + ' · 按' + SORT_OPTIONS.find(([id]) => id === sortOnSearch)[1] + '排序'),
        browseOpen && h('div', { id: 'bt-browse-panel' },
          appearanceSwitch('下滑自动收起上下栏', autoHideBars, () => {
            setAutoHideBars(!autoHideBars);
            saveBrowsing(AUTO_HIDE_BARS, autoHideBars ? '0' : '1', '下滑自动收起上下栏');
          }, 'bt-browse-bars', '在搜索结果和收藏中，上滑或点「显示上下栏」恢复。'),
          appearanceSwitch('默认折叠筛选栏', collapseOnSearch, () => {
            setDefaultCollapse(!collapseOnSearch);
            saveBrowsing(DEFAULT_COLLAPSE, collapseOnSearch ? '0' : '1', '默认折叠筛选栏');
          }, 'bt-browse-collapse', '下次搜索时' + (collapseOnSearch ? '收起' : '展开') + '筛选区，保留筛选条件。'),
          h('div', { className: 'bt-p-browse-sort' },
            h('label', { htmlFor: 'bt-browse-sort' }, '默认搜索排序'),
            h('select', {
              id: 'bt-browse-sort', 'aria-label': '默认搜索排序', 'aria-describedby': 'bt-browse-sort-note',
              value: searchSortValue(sortOnSearch),
              onChange: e => {
                const choice = readSearchSort(e.target.value);
                if (!choice || choice === sortOnSearch) return;
                setDefaultSearchSort(choice);
                saveBrowsing(DEFAULT_SEARCH_SORT, searchSortValue(choice), '默认搜索排序');
              },
            }, SORT_OPTIONS.map(([id, label]) => h('option', { key: id, value: searchSortValue(id) }, label)))
          ),
          h('span', { className: 'bt-p-look-description', id: 'bt-browse-sort-note' },
            '下次搜索时生效，当前结果和升降序保持不变。')
        )
      );
      const colorPicker = h(AccentEditor, { current:customColor, active:accent==='custom',
        preview:previewAccent, commit:commitAccent, notify:showToast, focusAfterCommit });
      const appearancePanel = appearanceOpen && h('section', {
        id: 'bt-appearance-panel', className: 'bt-p-settings bt-p-look', 'aria-label': '外观与自定义',
      },
        h('div', { className: 'bt-p-look-heading' },
          h('strong', null, '外观与自定义'),
          h('button', {
            type: 'button', className: 'bt-p-hit', onClick: closeAppearance, 'aria-label': '关闭外观与自定义',
          }, '✕')
        ),
        h('div', { className: 'bt-p-look-card' },
          appearanceSwitch('玻璃底栏', glassEnabled, toggleGlass, 'bt-glass-description',
            glassEnabled ? '调节时可直接查看下方底栏' : '普通底栏，已保留磨砂设置'),
          frostControls
        ),
        h('div', { className: 'bt-p-look-card' },
          h('strong', null, '主题强调色'),
          h('span', { className: 'bt-p-look-description' }, '用于面板、主按钮、选中项和底栏高亮'),
          h('div', { role: 'group', 'aria-label': '主题强调色', className: 'bt-p-look-options bt-p-palette' },
            ACCENTS.map(([key, name, light, dark]) => h('button', {
              key, type: 'button', 'data-accent-color': key, 'aria-label': '主题强调色：' + name,
              'aria-pressed': accent === key,
              onClick: () => {
                if (key === accent) return;
                commitAccent();
                setAccent(key);
                if (!saveStr(ACCENT_KEY, key)) showToast('强调色未保存，仅本次生效', 'error');
              },
            },
              h('span', { className: 'bt-p-look-dot', 'aria-hidden': 'true', style: { '--tone-light': light, '--tone-dark': dark } },
                accent === key ? '✓' : ''),
              name
            ))
          ),
          appearanceSwitch('面板渐变', panelGradient, () => {
            setPanelGradient(!panelGradient);
            if (!saveStr(PANEL_GRADIENT, panelGradient ? '0' : '1')) showToast('面板渐变未保存，仅本次生效', 'error');
          }, 'bt-panel-gradient-description', panelGradient ? '面板光晕跟随主题强调色' : '纯色面板，保留底栏磨砂')
        ),
        colorPicker,
        h('div', { className: 'bt-p-look-card bt-p-layout' },
          h('button', {
            type: 'button', id: 'bt-layout-trigger', 'aria-expanded': layoutOpen,
            'aria-controls': layoutOpen ? 'bt-layout-panel' : undefined, 'aria-describedby': 'bt-layout-summary',
            onClick: () => setLayoutOpen(open => !open),
          }, '页面布局'),
          h('span', { id: 'bt-layout-summary', className: 'bt-p-look-description' },
            '搜索结果 · ' + layoutSummary(pageLayouts.search) + '　收藏 · ' + layoutSummary(pageLayouts.fav)),
          layoutOpen && h('div', { id: 'bt-layout-panel' },
            layoutControls('search'), layoutControls('fav'),
            h('span', { className: 'bt-p-look-description' }, '空间不足时自动减少列数，宽度恢复后按所选列数显示。'))
        ),
        browsingCard,
        resetAppearance
          ? h('div', { role: 'group', 'aria-labelledby': 'bt-look-confirm', className: 'bt-p-look-reset' },
              h('div', { id: 'bt-look-confirm' }, '仅恢复玻璃底栏、磨砂强度、配色和面板渐变。搜索、来源和收藏等设置保持不变。页面布局和浏览习惯也会保留。'),
              h('button', { type: 'button', ref: appearanceCancelRef, onClick: cancelAppearanceReset }, '取消'),
              h('button', { type: 'button', onClick: restoreAppearance }, '确认恢复'))
          : h('button', {
              type: 'button', className: 'bt-p-look-reset-button', ref: appearanceResetRef,
              onClick: () => {
                setResetAppearance(true);
                focusAfterCommit([() => appearanceCancelRef.current]);
              },
            }, '恢复外观默认')
      );

      const healthRetryDisabled = healthLoading || !!network.issue || draftChanged || !healthStats.failed.length;
      const healthRows = healthFailedOnly ? healthStats.failed : healthReport?.sources || [];
      const healthActionStyle = {
        flex:'1 1 82px', minHeight:38, minWidth:0, padding:'6px 8px', borderRadius:9,
        fontSize:12.5, fontWeight:600, border:'1px solid ' + C.borderStrong, cursor:'pointer',
      };
      // 源设置弹层（渲染在插件容器内，不污染 document.body）
      const settingsPanel = settingsOpen && h('div', {
        id: 'bt-p-settings-panel',
        className: 'bt-p-settings',
        ref: (el) => { settingsPanelRef.current = el; },
        // 可编程聚焦（tabIndex=-1，不进 Tab 顺序）：「清空已取用记录」点击后变禁用，
        // 焦点由 focusAfterCommit 落到设置面板本身，不落 body。
        tabIndex: -1,
        style: { marginBottom: 12, padding: 14 },
      },
        h('div', { style: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 10 } },
          h('div', { style: { display: 'flex', alignItems: 'center', gap: 8 } },
            h('strong', { style: { fontSize: 13.5, color: C.text } }, '⚙️ 数据源与镜像设置'),
            h('span', { style: { fontSize: 12, color: C.muted } }, '已选择 ' + sourceDraft.length + '/' + SOURCE_IDS.length)
          ),
          h('button', {
            type: 'button',
            onClick: () => {
              setSettingsOpen(false);
              // 点“关闭”卸载设置面板后，焦点回到“源设置”按钮。
              focusAfterCommit([() => settingsButtonRef.current]);
            },
            'aria-label': '关闭源设置',
            title: '关闭源设置',
            className: 'bt-p-hit',
            style: { background: 'none', border: 'none', cursor: 'pointer', fontSize: 15, padding: 0, color: C.muted },
          }, '✕')
        ),
        network.issue && h('div', { role: 'alert', className: 'bt-p-source-alert',
          style: { display:'flex', flexWrap:'wrap', alignItems:'center', gap:8, marginBottom:12, color:C.errText, fontSize:12, lineHeight:1.6 } },
          h('span', { style:{ flex:'1 1 170px' } }, network.issue + '。搜索和测速已暂停。'),
          h('button', { type:'button', className:'bt-p-btn', onClick:rereadNetwork,
            style:{ minHeight:36, padding:'5px 10px', borderRadius:8, color:C.text, background:C.layer2, border:'1px solid '+C.border } }, '重新读取来源设置')
        ),
        frostControls,
        !glassEnabled && h('button', { type: 'button', className: 'bt-p-look-reset-button', onClick: openAppearance },
          '普通底栏 · 调整外观'),
        h('div', { style: { fontSize: 12, color: C.muted, marginBottom: 6 } }, '保存后，「全部」搜索和测速只使用以下来源。可在搜索页单独选择其他来源。'),
        h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6, marginBottom: 8 } },
          h('button', {
            onClick: () => chooseSources(SOURCE_IDS.slice()), disabled: !!network.readOnly,
            style: { padding: '3px 9px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 11.5, cursor: 'pointer', minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' },
          }, '全选'),
          h('button', {
            onClick: () => chooseSources(CORE_SOURCES.slice()), disabled: !!network.readOnly,
            style: { padding: '3px 9px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 11.5, cursor: 'pointer', minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' },
          }, '仅核心 6 源'),
          h('button', {
            onClick: () => chooseSources(DEFAULT_ALL_SOURCES.slice()), disabled: !!network.readOnly,
            style: { padding: '3px 9px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 11.5, cursor: 'pointer', minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center' },
          }, '恢复默认')
        ),
        h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 8, marginBottom: 12 } },
          SOURCE_META.map((s) => h('label', {
            key: s.id, className:'bt-p-source-option',
            style: {
              display: 'inline-flex', alignItems: 'center', gap: 5, fontSize: 12, color: C.text,
              padding: '4px 9px', borderRadius: 8, border: '1px solid ' + (sourceDraft.includes(s.id) ? accentTint(.35) : C.border),
              background: sourceDraft.includes(s.id) ? 'color-mix(in srgb,var(--bt-accent) 6%,' + C.layer + ')' : C.layer2, cursor: 'pointer',
            },
          },
            h('input', {
              type: 'checkbox',
              checked: sourceDraft.includes(s.id), disabled: !!network.readOnly, 'aria-label': '启用来源 ' + s.label,
              onChange: () => toggleEnabledSource(s.id),
              style: { margin: 0, cursor: 'pointer' },
            }),
            s.label
          ))
        ),
        h('div', { style: { fontSize: 12, color: C.muted, marginBottom: 4 } }, '磁力猫镜像列表（逗号或换行分隔，仅公网域名）：'),
        h('div', { style: { display: 'flex', gap: 6, marginBottom: 12 } },
          h('input', {
            value: mirrorDraft, disabled: !!network.readOnly, 'aria-label': '磁力猫镜像列表',
            'aria-invalid': !validatedMirrors && !network.readOnly ? 'true' : undefined,
            onChange: (e) => changeMirrorDraft(e.target.value),
            placeholder: DEFAULT_MIRRORS,
            style: { flex: 1, minWidth: 0, padding: '6px 9px', borderRadius: 8, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, fontSize: 12 },
          }),
          h('button', {
            onClick: () => changeMirrorDraft(DEFAULT_MIRRORS), disabled: !!network.readOnly,
            style: { padding: '6px 10px', borderRadius: 8, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer' },
          }, '恢复默认')
        ),
        h('label', {
          style: {
            display: 'inline-flex', alignItems: 'center', gap: 6, fontSize: 12, color: C.text,
            marginBottom: 12, cursor: 'pointer',
          },
        },
          h('input', {
            type: 'checkbox',
            checked: appendTrackers,
            onChange: (e) => {
              const next = !!e.target.checked;
              if (!saveStr('bt-append-trackers', next ? '1' : '0')) {
                showToast('保存设置失败：本地存储不可用或空间已满', 'error');
                return;
              }
              setAppendTrackers(next);
            },
            style: { margin: 0, cursor: 'pointer' },
          }),
          '磁力链自动附加公共 Tracker（加速获取元数据）'
        ),
        !network.readOnly && !validatedMirrors && h('div', {
          role:'alert', style:{ color:C.errText, fontSize:12, marginBottom:8, lineHeight:1.6 },
        }, '磁力猫镜像无效，请填写最多 6 个公网域名，不含端口或路径。清空并保存可恢复默认镜像。'),
        draftChanged && validatedMirrors && !network.readOnly && h('div', {
          role:'status', style:{ color:C.muted, fontSize:12, marginBottom:8 },
        }, '来源设置尚未保存。保存后可测速，关闭将放弃本次修改。'),
        h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', marginBottom: healthReport ? 10 : 0 } },
          h('button', {
            onClick: saveSettings, disabled: !!network.readOnly || !sourceDraft.length || !validatedMirrors,
            style: { padding: '6px 14px', borderRadius: 8, border: 'none', background: brandFill, color: C.onBrand, fontSize: 12, fontWeight: 500, cursor: 'pointer' },
          }, '保存设置'),
          h('button', {
            onClick: () => runHealthCheck(true),
            // 阶段39（F3）：加载中不用原生 disabled（会把焦点踢到 body）；改用 aria-disabled
            // 让按钮保持可聚焦、焦点留在原按钮，连续触发由 runHealthCheck 同步去重。
            'aria-disabled': healthLoading || network.issue || draftChanged ? 'true' : undefined,
            style: { padding: '6px 12px', borderRadius: 8, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: healthLoading ? 'default' : 'pointer', opacity: healthLoading ? 0.6 : 1 },
          }, healthLoading ? '测试中…' : '测速已启用源'),
          h('button', {
            onClick: (e) => {
              const trigger = e && e.currentTarget;
              if (!saveJson(GRABBED_KEY, [])) {
                showToast('清空已取用记录失败：本地存储不可用', 'error');
                return;
              }
              setGrabbedList([]);
              // 按钮随记录清空变为 disabled（不可聚焦）：提交后把焦点交给设置面板本身，不落 body。
              focusAfterCommit([
                () => trigger,
                () => settingsPanelRef.current,
                () => settingsButtonRef.current,
              ]);
              showToast('已清空已取用记录');
            },
            disabled: grabbedList.length === 0,
            style: {
              padding: '6px 12px', borderRadius: 8, border: '1px solid ' + C.borderStrong,
              background: C.layer, color: grabbedList.length ? C.errText : C.muted, fontSize: 12,
              cursor: grabbedList.length ? 'pointer' : 'default', opacity: grabbedList.length ? 1 : 0.5,
            },
          }, grabbedList.length ? ('清空已取用记录 (' + grabbedList.length + ')') : '清空已取用记录')
        ),
        healthReport && !draftChanged && h('div', { className: 'bt-p-healthpanel', 'aria-busy':healthLoading },
          (() => {
            const { failed, ok, missing } = healthStats;
            const summary = '可用 ' + ok + ' · 异常 ' + failed.length + (missing ? ' · 未测 ' + missing : '');
            return h('div', { 'aria-live':'polite', style: { padding: '8px 12px', borderRadius: 12, background: C.layer2, marginBottom: 8, fontSize:12.5 } },
              failed.length && !healthFailedOnly ? h('details', null,
                h('summary', { style: { cursor: 'pointer', minHeight: 40, boxSizing: 'border-box', padding: '11px 0', fontWeight: 600 } }, summary + '　异常详情'),
                failed.map(row => h('div', { key: row.id, style: { padding: '6px 0', overflowWrap: 'anywhere', color: C.errText } },
                  row.label + ' · ' + healthResultText(row)))
              ) : h('strong', null, summary),
              h('div', { 'aria-hidden': true, style: { display: 'flex', gap: 3, height: 6, borderRadius: 8, overflow: 'hidden', marginTop: 6 } },
                [ok, failed.length, missing].map((n,i) => n ? h('span', { key: i, style: { flex: n, background: [C.okText,C.errText,C.borderStrong][i] } }) : null))
            );
          })(),
          h('div', { style:{display:'flex', flexWrap:'wrap', gap:8, marginBottom:6} },
            h('button', {
              type:'button', className:'bt-p-btn bt-p-health-filter', 'aria-pressed':String(healthFailedOnly),
              onClick:() => { revealHealthRef.current = true; setHealthFailedOnly(active => !active); },
              style:{ ...healthActionStyle, background:healthFailedOnly ? brandFill : C.layer,
                color:healthFailedOnly ? C.onBrand : C.text, borderColor:healthFailedOnly ? C.brand : C.borderStrong },
            }, '仅异常'),
            h('button', {
              type:'button', className:'bt-p-btn bt-p-health-retry',
              'aria-disabled':healthRetryDisabled ? 'true' : undefined,
              onClick:() => runHealthCheck(true, true),
              style:{ ...healthActionStyle, background:C.layer2, color:healthRetryDisabled ? C.muted : C.text,
                cursor:healthRetryDisabled ? 'default' : 'pointer' },
            }, healthLoading ? '复测中…' : '复测异常')
          ),
          healthFailedOnly && !healthStats.failed.length && h('div', {
            style:{ padding:'8px 2px', color:C.text, fontSize:12.5 },
          }, '当前没有异常来源'),
          h('div', { style: { color: C.muted, padding: '4px 2px', whiteSpace: 'normal' } },
            '测速使用示例关键词。复测只更新已启用的异常来源。'),
          healthReport.partial && h('div', {
            className: 'bt-p-healthwarn',
            // 阶段25 既有布局契约：partial 行内联保留可换行语义（VM 测试按内联 style 查找该行），玻璃外观由 .bt-p-healthwarn 承载。
            style: { whiteSpace: 'normal', overflowWrap: 'anywhere', wordBreak: 'break-word' },
          }, '部分来源未在 25 秒内完成，已显示其余结果；可点击『测速已启用源』重试'),
          healthRows.map((s) => h('div', {
            key: s.id, 'data-health-id':s.id, 'data-checked-at':s.checkedAt,
            style: { display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: '2px 8px', padding: '7px 2px', fontSize:12, lineHeight:1.5, borderBottom: '1px solid ' + C.border },
          },
            h('span', { style: { fontWeight: 500, color: C.text, minWidth: 0, overflowWrap:'anywhere' } }, (s.ok ? '🟢 ' : '🔴 ') + s.label),
            h('span', { style: { color: s.ok ? C.okText : C.errText, minWidth: 0, textAlign: 'right', overflowWrap: 'anywhere', wordBreak: 'break-word' } },
              healthResultText(s) + ' (' + s.latencyMs + 'ms)',
              h('time', { dateTime:s.checkedAt, title:new Date(s.checkedAt).toLocaleString(), style:{ color:C.muted, whiteSpace:'nowrap' } },
                ' · ' + new Date(s.checkedAt).toTimeString().slice(0,8)))
          )),
          !healthFailedOnly && healthStats.missing > 0 && healthScope.filter(s => !healthRows.some(r => r.id === s.id)).map(s =>
            h('div', { key:s.id, style:{color:C.muted, padding:'6px 2px'} }, '⚪ ' + s.label + ' · 未测'))
        )
      );

      // 收藏过滤结果（只做搜索过滤，保持收藏存储顺序）
      const filteredFavorites = useMemo(() => {
        const expr = parseFilterExpr(favFilter);
        if (!expr.pos.length && !expr.neg.length) return favoriteRows;
        return favoriteRows.filter((r) => matchesLocalFilter(r, expr));
      }, [favoriteRows, favFilter]);
      // 收藏排序结果：在筛选结果之上排序（不改动 favorites 原数组）；窗口切片、计数、
      // 批量复制与导出 .txt 都基于它，JSON 备份与清空仍针对全部 favorites。
      const sortedFavorites = useMemo(() => sortFavorites(filteredFavorites, favSort), [filteredFavorites, favSort]);
      // key 始终按「完整筛选 + 排序结果」计算，再与窗口切片一一对应，筛选/排序/追加批次时卡片 key 不漂移。
      const favoriteItemKeys = useMemo(() => stableItemKeys(sortedFavorites, 'fav-'), [sortedFavorites]);
      // 窗口化渲染：只构建前 favVisibleLimit 张卡片；上限按实际筛选结果长度收敛，
      // 删除或筛选变少后不会留下空档，「显示更多」按钮也会在全部显示后消失。
      // 批量复制磁力 / 导出 .txt 仍读取完整 sortedFavorites（顺序与当前排序一致）。
      const favoritesShown = Math.min(favVisibleLimit, sortedFavorites.length);
      const renderedFavorites = useMemo(
        () => sortedFavorites.slice(0, favoritesShown),
        [sortedFavorites, favoritesShown],
      );
      useEffect(() => {
        if (typeof window === 'undefined' || !window.addEventListener) return;
        const refresh = event => {
          const local = event.type === 'bt-search-collection-change';
          if (local && event.detail?.sender === panelToken.current) return;
          const key = local ? event.detail?.key : event.key;
          if (key === null || key === FAVORITES_KEY) refreshFavoriteState(loadFavoritesState());
          if (key !== null && key !== FAVORITE_TAGS_KEY) return;
          const latest = readFavoriteTags();
          if (latest.issue) return showToast(latest.issue, 'warn');
          if (latest.raw === tagState.raw) return;
          const active = containerRef.current?.ownerDocument?.activeElement;
          if (active) {
            for (const [tag, button] of favTagRemoveRefs.current) {
              if (!latest.items.includes(tag) && button.parentElement?.contains(active)) {
                focusTagNeighbor(tag);
                break;
              }
            }
          }
          setTagState(latest);
        };
        window.addEventListener('storage', refresh);
        window.addEventListener('bt-search-collection-change', refresh);
        return () => {
          window.removeEventListener('storage', refresh);
          window.removeEventListener('bt-search-collection-change', refresh);
        };
      }, [tab, tagState, sortedFavorites]);

      const renderedFavoriteKeys = favoriteItemKeys.slice(0, renderedFavorites.length);
      const favoritesRemaining = sortedFavorites.length - renderedFavorites.length;
      const favoritesLiveText = tab === 'favorites' && sortedFavorites.length > 0
        ? ('已显示 ' + renderedFavorites.length + ' / ' + sortedFavorites.length + ' 条收藏')
        : '';

      // 只在有可读内容的页面启用。保留原来的 DOM 与占位，避免收起本身引发滚动和列数变化。
      const autoBars = autoHideBars && !settingsOpen && !appearanceOpen &&
        (tab === 'search' ? pageItems.length > 0 : tab === 'favorites' && renderedFavorites.length > 0);
      const canCollapseBars = autoBars && !bulkVisible && !pendingFavorite && !importPreview && !fileView;
      const hiddenBars = canCollapseBars && barsHidden;
      const restoreBars = () => {
        setBarsHidden(false);
        focusAfterCommit([() => tabRefs.current[tab]]);
      };
      useLayoutEffect(() => {
        const root = containerRef.current;
        const win = root?.ownerDocument?.defaultView;
        if (!autoBars || !win) return;
        const head = root.querySelector('.bt-p-search-row,.bt-p-favbar');
        const measure = () => {
          root.style.setProperty('--bt-habit-limit', Math.max(64, Math.floor(root.clientHeight * 0.35)) + 'px');
          if (head) root.style.setProperty('--bt-head-clear', (head.offsetHeight + 12) + 'px');
        };
        measure();
        const observer = head && win.ResizeObserver && new win.ResizeObserver(measure);
        if (observer) { observer.observe(head); observer.observe(root); }
        return () => {
          observer?.disconnect();
          root.style.removeProperty('--bt-head-clear');
          root.style.removeProperty('--bt-habit-limit');
        };
      }, [autoBars, tab]);
      useLayoutEffect(() => {
        if (!hiddenBars) return;
        const root = containerRef.current;
        shaftRef.current?.cancel();
        const bars = root?.querySelectorAll?.('.bt-p-search-row,.bt-p-favbar,.shaft-dock');
        bars?.forEach(el => el.setAttribute('inert', ''));
        return () => bars?.forEach(el => el.removeAttribute('inert'));
      }, [hiddenBars]);
      useEffect(() => {
        const root = containerRef.current;
        if (!canCollapseBars || !root?.addEventListener) {
          if (barsHidden) setBarsHidden(false);
          return;
        }
        let edge = root.scrollTop;
        // 累计同方向距离，滚轮的细微抖动、触屏回弹和短页不会反复切换。
        const followScroll = () => {
          const top = Math.min(Math.max(0, root.scrollTop), Math.max(0, root.scrollHeight - root.clientHeight));
          readingTopRef.current = top;
          const active = root.ownerDocument?.activeElement;
          const editing = active && root.contains(active) && (active.matches('input,textarea,select,[contenteditable=true]') ||
            (active.matches(':focus-visible') && active.closest('.bt-p-search-row,.bt-p-favbar,.shaft-dock')));
          if (editing || dockRef.current?.matches?.(':active')) {
            edge = top;
            if (hiddenBars) setBarsHidden(false);
          } else if (hiddenBars) {
            edge = Math.max(edge, top);
            if (top < 80 || edge - top >= 24) setBarsHidden(false);
          } else {
            edge = Math.min(edge, top);
            if (top >= 128 && top - edge >= 48) setBarsHidden(true);
          }
        };
        root.addEventListener('scroll', followScroll, { passive: true });
        return () => root.removeEventListener('scroll', followScroll);
      }, [canCollapseBars, barsHidden, tab]);

      // 阶段56：首页最近搜索区由纯文本块升级为静态玻璃信息面板（className bt-p-home）；文字/胶囊/统计文案与行为不变。
      const homePanel = h('div', { className: 'bt-p-home' },
        h('div', { style: { marginBottom: 8, fontSize: 12.5, color: C.muted } }, '最近搜索（按 / 快速聚焦搜索框）'),
        history.length === 0
          ? h('div', { className: 'bt-p-empty bt-p-empty-mini' },
              h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, '⌕'),
              h('span', { className: 'bt-p-empty-desc' }, '还没有搜索记录，试试上方搜索框。'))
          : h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 7 } },
              history.slice(0, 10).map((kw, i) => {
                const fav = hasFavoriteTag(kw);
                return h('span', {
                  key: 'home-hist-' + kw + '-' + i,
                  className: 'bt-p-histpill',
                },
                  h('button', {
                    type: 'button',
                    onClick: () => runSearch(kw),
                    style: { border: 'none', background: 'transparent', color: C.text, cursor: 'pointer', fontSize: 12, padding: 0 },
                  }, kw),
                  h('button', {
                    type: 'button',
                    title: fav ? '移出收藏标签' : '收藏到标签',
                    'aria-label': (fav ? '移出收藏标签：' : '收藏到标签：') + kw,
                    'aria-pressed': fav ? 'true' : 'false',
                    onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); toggleFavoriteTag(kw); },
                    className: 'bt-p-hit',
                    style: { border: 'none', background: 'transparent', cursor: 'pointer', fontSize: 12, padding: 0, color: fav ? C.starGlyph : C.muted },
                  }, fav ? '★' : '☆')
                );
              })
            ),
        favoriteTags.length > 0 && h('div', { style: { marginTop: 12 } },
          h('div', { style: { marginBottom: 8, fontSize: 12.5, color: C.muted } }, '★ 收藏标签（点标签即搜）'),
          h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 7 } },
            favoriteTags.map((tg) => h('span', {
              key: 'home-ft-' + tg,
              className: 'bt-p-favpill',
            },
              h('button', {
                type: 'button',
                title: '按收藏标签搜索：' + tg,
                onClick: () => runSearch(tg),
                style: { border: 'none', background: 'transparent', color: C.text, cursor: 'pointer', fontSize: 12, padding: 0 },
              }, tg),
              h('button', {
                type: 'button',
                title: '移除收藏标签',
                'aria-label': '移除收藏标签：' + tg,
                ref: (el) => { if (el) favTagRemoveRefs.current.set(tg, el); else favTagRemoveRefs.current.delete(tg); },
                onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); removeFavoriteTag(tg, { trigger: e && e.currentTarget }); },
                className: 'bt-p-hit',
                style: { border: 'none', background: 'transparent', color: C.muted, cursor: 'pointer', fontSize: 12, padding: 0 },
              }, '×')
            ))
          )
        ),
        h('div', { style: { marginTop: 14, fontSize: 12.5, color: C.muted } },
          (favoritesBlocked ? '收藏只读，请到收藏页重新读取' : '已收藏 ' + favorites.length + ' 条') + ' · 已启用「全部」聚合源：' + enabledSources.map((id) => SOURCE_LABEL[id] || id).join(' / ')
        )
      );

      // 常驻 live region 的文本：Toast 文案 + 收藏已显示计数 + 流式「有 N 条新结果」摘要
      // （视觉由 .bt-p-sr-only 隐藏）；计数进入 live region 后，「显示更多」与筛选/排序导致的
      // 可见条数变化都能被读屏播报，且不再单独给计数元素挂 aria-live 造成重复播报。
      const liveText = [
        toast || '',
        favoritesLiveText,
        streamFreeze
          ? (pendingNewCount > 0 ? ('有 ' + pendingNewCount + ' 条新结果') : '有新的结果')
          : '',
      ].filter(Boolean).join('；');

      // 阶段73：卡片高光绘制 helper——由 requestAnimationFrame 回调调用（每帧最多一次 getBoundingClientRect + 变量写入 + 标记）。
      const paintCardGlare = (card, e) => {
        const r = card.getBoundingClientRect();
        if (!r || r.width <= 0 || r.height <= 0) return;
        card.style.setProperty('--bt-card-gx', (Math.round((e.clientX - r.left) * 10) / 10) + 'px');
        card.style.setProperty('--bt-card-gy', (Math.round((e.clientY - r.top) * 10) / 10) + 'px');
        card.setAttribute('data-card-glare', 'on');
      };

      return h('div', {
        ref: containerRef,
        className: 'bt-p-root',
        'data-bt-accent': accent,
        'data-bt-panel-gradient': panelGradient ? 'on' : 'off',
        'data-bt-fav-pending': pendingFavorite?.kind,
        'data-bt-bars': autoBars ? (hiddenBars ? 'hidden' : 'shown') : 'off',
        onFocusCapture: e => {
          if (hiddenBars && !e.target.closest('.bt-p-restore-bars') &&
            e.target.matches('input,textarea,select,[contenteditable=true],:focus-visible')) setBarsHidden(false);
        },
        onKeyDownCapture: e => {
          if (!hiddenBars || isImeComposing(e)) return;
          if (e.key === 'Escape') {
            e.preventDefault();
            e.stopPropagation();
            restoreBars();
          } else if (e.key === 'Tab' && !e.target.closest('.bt-p-restore-bars')) setBarsHidden(false);
        },
        style: { padding: '14px 14px 0', height: '100%', overflow: 'auto', color: C.text, boxSizing: 'border-box', position: 'relative',
          '--bt-tone-light': palette[2], '--bt-tone-dark': palette[3], ...customStyle },
        // 阶段72：卡片指针跟随镜面高光——事件委托在根容器，指针进入 .bt-p-card 时写入该卡片的
        // --bt-card-gx/--bt-card-gy（px）并置 data-card-glare="on"；离开卡片/根容器时仅移除标记（伪元素淡出）。
        // 阶段73：pointermove 只记录最新坐标并请求动画帧，合帧后由 paintCardGlare 每帧最多写入一次；
        // 离开/取消/根容器滚动（onScroll）时取消待绘帧并清除标记，避免滚动后高光停在旧位置。
        // 触屏与 prefers-reduced-motion 不启用；forced-colors 由 CSS 隐藏 ::after。
        onPointerMove: (e) => {
          if (!e || e.pointerType === 'touch' || prefersReducedMotion()) return;
          const target = e.target;
          const card = target && typeof target.closest === 'function' ? target.closest('.bt-p-card') : null;
          const prev = cardGlareRef.current;
          if (prev && prev !== card) prev.removeAttribute('data-card-glare');
          cardGlareRef.current = card || null;
          if (!card) { cardGlarePendingRef.current = null; return; }
          cardGlarePendingRef.current = { card: card, clientX: e.clientX, clientY: e.clientY };
          if (!cardGlareRafRef.current) {
            const schedule = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : function (fn) { return setTimeout(fn, 16); };
            cardGlareRafRef.current = schedule(() => {
              cardGlareRafRef.current = 0;
              const pending = cardGlarePendingRef.current;
              cardGlarePendingRef.current = null;
              if (!pending || pending.card !== cardGlareRef.current) return;
              paintCardGlare(pending.card, pending);
            }) || 1;
          }
        },
        onPointerLeave: () => {
          if (cardGlareRafRef.current) {
            if (typeof cancelAnimationFrame === 'function') cancelAnimationFrame(cardGlareRafRef.current); else clearTimeout(cardGlareRafRef.current);
            cardGlareRafRef.current = 0;
          }
          cardGlarePendingRef.current = null;
          const prev = cardGlareRef.current;
          if (prev) prev.removeAttribute('data-card-glare');
          cardGlareRef.current = null;
        },
        onPointerCancel: () => {
          if (cardGlareRafRef.current) {
            if (typeof cancelAnimationFrame === 'function') cancelAnimationFrame(cardGlareRafRef.current); else clearTimeout(cardGlareRafRef.current);
            cardGlareRafRef.current = 0;
          }
          cardGlarePendingRef.current = null;
          const prev = cardGlareRef.current;
          if (prev) prev.removeAttribute('data-card-glare');
          cardGlareRef.current = null;
        },
        onScroll: () => {
          if (cardGlareRafRef.current) {
            if (typeof cancelAnimationFrame === 'function') cancelAnimationFrame(cardGlareRafRef.current); else clearTimeout(cardGlareRafRef.current);
            cardGlareRafRef.current = 0;
          }
          cardGlarePendingRef.current = null;
          const prev = cardGlareRef.current;
          if (prev) prev.removeAttribute('data-card-glare');
          cardGlareRef.current = null;
        },
      },
        h('style', {}, [
          // 卡片边框/选中态/悬停态统一走 CSS：选中态用 data-selected，hover 不再用 !important/box-shadow 压过选中态。
          // 阶段62：轻量玻璃纸面——不带 backdrop-filter（结果/收藏长列表保持滚动流畅），以 4% 品牌折射 +
          // layer-1 94%→98% 半透明渐变 + 顶部内高光/柔影统一内容卡片材质；左侧来源色条仍由内联 borderLeft 保留。
          '.bt-p-card{border:1px solid color-mix(in srgb,' + C.border + ' 86%,transparent);background-color:' + C.layer + ';background-image:radial-gradient(120% 160% at 0% -20%,color-mix(in srgb,var(--bt-accent) 4%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05);transition:border-color .16s ease,background-color .16s ease,box-shadow .18s ease}',
          // 选中态同样带玻璃纸面基底（layer-1 + 3%→5% 品牌染色），避免半透明纯色叠加页面导致浅色主题次要文字跌到 4.5:1 以下。
          '.bt-p-card[data-selected="true"]{border-color:' + C.brand + ';background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 3%,' + C.layer + '),color-mix(in srgb,var(--bt-accent) 5%,' + C.layer + '))}',
          '@media (hover:hover){.bt-p-card:hover{border-color:' + C.borderStrong + '}}',
          '.bt-p-card[data-selected="true"]:hover{border-color:' + C.brand + '}',
          // 阶段72：结果/收藏卡片玻璃的指针跟随镜面高光（与阶段61导航同源）——::after 在卡片纸面上叠加柔和白色镜芯 + 品牌色折射；
          // z-index:-1 + isolation:isolate 使其位于卡片背景之上、文字之下；指针位置由根容器 onPointerMove 写入 --bt-card-gx/--bt-card-gy（px）。
          '.bt-p-card{position:relative;isolation:isolate}',
          '.bt-p-card::after{content:"";position:absolute;inset:0;border-radius:inherit;pointer-events:none;z-index:-1;background:radial-gradient(180px circle at var(--bt-card-gx,50%) var(--bt-card-gy,0%),rgba(255,255,255,.14),rgba(255,255,255,.04) 40%,transparent 72%),radial-gradient(320px circle at calc(var(--bt-card-gx,50%) + 16px) calc(var(--bt-card-gy,0%) + 12px),color-mix(in srgb,var(--bt-accent) 16%,transparent),transparent 72%);opacity:0;transition:opacity .18s ease}',
          '.bt-p-card[data-card-glare="on"]::after{opacity:1}',
          '@media (prefers-reduced-motion: reduce){.bt-p-card::after{display:none}}',
          // 阶段64：空态/加载态玻璃纸面——与结果卡片同一材质（品牌折射 + layer-1 94%→98% 渐变 + 内高光/柔影，无 backdrop-filter）。
          // 空态使用 42px 玻璃图标徽章 + 标题/描述分层；迷你空态（嵌在首页/标签面板内的提示）复用同一徽章但去掉外层面板。
          // 品牌折射取 4%（与卡片一致）：6% 会让浅色主题次要文字跌到 4.46:1，4% 合成底上 muted 为 4.58:1（≥4.5）。
          '.bt-p-empty{display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;gap:6px;padding:22px 18px 20px;margin:10px 0 6px;border:1px solid color-mix(in srgb,' + C.border + ' 80%,transparent);border-radius:14px;background-color:' + C.layer + ';background-image:radial-gradient(130% 170% at 50% -30%,color-mix(in srgb,var(--bt-accent) 4%,transparent),transparent 58%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05);color:' + C.muted + '}',
          '.bt-p-empty-icon{display:inline-flex;align-items:center;justify-content:center;box-sizing:border-box;width:42px;height:42px;flex:none;border-radius:999px;border:1px solid color-mix(in srgb,var(--bt-accent) 26%,' + C.border + ');background:radial-gradient(120% 160% at 30% -20%,color-mix(in srgb,var(--bt-accent) 14%,transparent),transparent 60%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));color:' + C.brand + ';font-size:19px;line-height:1;box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 2px 6px -3px rgba(15,23,42,.14)}',
          '.bt-p-empty-title{font-size:13.5px;font-weight:600;line-height:1.5;color:' + C.text + '}',
          '.bt-p-empty-desc{font-size:12.5px;line-height:1.65;max-width:420px;color:' + C.muted + '}',
          '.bt-p-empty-hint{font-size:12px;line-height:1.6;max-width:420px;color:' + C.muted + '}',
          '.bt-p-empty-body{display:flex;flex-direction:column;align-items:center;gap:6px;max-width:100%;overflow-wrap:anywhere}',
          '.bt-p-empty[data-tone="error"]{border-color:color-mix(in srgb,' + C.err + ' 32%,' + C.border + ')}',
          '.bt-p-empty[data-tone="error"] .bt-p-empty-title{color:' + C.errText + '}',
          '.bt-p-empty[data-tone="error"] .bt-p-empty-icon{color:' + C.errText + ';border-color:color-mix(in srgb,' + C.err + ' 34%,' + C.border + ');background:linear-gradient(180deg,color-mix(in srgb,' + C.errText + ' 6%,' + C.layer + '),color-mix(in srgb,' + C.errText + ' 10%,' + C.layer + '))}',
          '.bt-p-empty-mini{flex-direction:row;justify-content:flex-start;text-align:left;gap:8px;padding:2px 0;margin:0;border:none;background:none;box-shadow:none}',
          '.bt-p-empty-mini .bt-p-empty-icon{width:28px;height:28px;font-size:14px;box-shadow:inset 0 1px 0 rgba(255,255,255,.45)}',
          // 阶段64：加载骨架继续静态（不加动画），仅把纸面材质升级为与结果卡一致的玻璃纸面。
          '.bt-p-skeleton{border:1px solid color-mix(in srgb,' + C.border + ' 86%,transparent);background-color:' + C.layer + ';background-image:radial-gradient(120% 160% at 0% -20%,color-mix(in srgb,var(--bt-accent) 4%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05)}',
          // 骨架占位条：以 label-secondary 20% 混透明，浅/深主题都清晰可见（旧 layer2 在浅色白卡上几乎不可见）。
          '.bt-p-skeleton .bt-p-sk-bar{background:color-mix(in srgb,' + C.muted + ' 20%,transparent)}',
          '@keyframes bt-p-empty-in{from{opacity:0;transform:translateY(4px)}to{opacity:1;transform:none}}',
          '@media (prefers-reduced-motion: no-preference){.bt-p-empty:not(.bt-p-empty-mini){animation:bt-p-empty-in .18s ease-out}}',
          '.bt-p-btn,.bt-p-chip{transition:background-color .14s ease,border-color .14s ease,color .14s ease}',
          '@media (hover:hover){.bt-p-btn:hover,.bt-p-chip:hover{filter:brightness(1.03)}}',
          '@media (hover:hover) and (prefers-reduced-motion: no-preference){.bt-p-btn:active,.bt-p-chip:active{transform:scale(.97)}}',
          // 阶段60：横滑工具条——隐藏原生滚动条（保留滚动/触摸/键盘能力），由 data-fade 在溢出侧显示 18px 渐隐；
          // 鼠标悬停时竖向滚轮在 JS 中转为横滑，到边界后放行页面纵向滚动。玻璃导航与按钮对比度不受影响。
          '.bt-p-scroll-tip{display:none;color:' + C.muted + ';font-size:11.5px;line-height:1.5;margin:0 0 6px}' +
            '.bt-p-hscroll[data-fade]+.bt-p-scroll-tip{display:block}' +
            '.bt-p-root .bt-p-hscroll .bt-p-chip:focus-visible{outline-offset:-2px}',
          '.bt-p-hscroll{overscroll-behavior-x:contain;-webkit-overflow-scrolling:touch;scrollbar-width:none;-ms-overflow-style:none}' +
            '.bt-p-hscroll::-webkit-scrollbar{display:none}' +
            '.bt-p-hscroll[data-fade="left"]{-webkit-mask-image:linear-gradient(to right,transparent 0,#000 18px,#000 100%);mask-image:linear-gradient(to right,transparent 0,#000 18px,#000 100%)}' +
            '.bt-p-hscroll[data-fade="right"]{-webkit-mask-image:linear-gradient(to right,#000 0,#000 calc(100% - 18px),transparent 100%);mask-image:linear-gradient(to right,#000 0,#000 calc(100% - 18px),transparent 100%)}' +
            '.bt-p-hscroll[data-fade="both"]{-webkit-mask-image:linear-gradient(to right,transparent 0,#000 18px,#000 calc(100% - 18px),transparent 100%);mask-image:linear-gradient(to right,transparent 0,#000 18px,#000 calc(100% - 18px),transparent 100%)}',
          // 占位符（placeholder）对比度：面板输入框全部是 React 内联样式渲染的，没有 ::placeholder
          // 规则时会沿用浏览器默认占位色——暗色主题下实测只有 3.41:1（rgb(117,117,117) 落在
          // rgb(35,35,36) 的输入底上），未达 WCAG AA 4.5:1；浅色主题也只有 4.61:1，勉强过线。
          // 统一改用主题 token --dsw-alias-label-secondary（与 C.muted 同源，随主题自动切换）：
          // 浅色 ≈5.80:1、暗色 ≈10.42:1，两主题均 ≥4.5:1，且与实际输入文字（C.text）仍有明显层次。
          // opacity:1 覆盖 Firefox 默认给占位符降透明度的行为（否则 Firefox 下仍会掉到 ~3:1）。
          '.bt-p-root input::placeholder,.bt-p-root textarea::placeholder{color:' + C.muted + ';opacity:1}',
          '.bt-p-root button:focus-visible,.bt-p-root a:focus-visible,.bt-p-root input:focus-visible,.bt-p-root select:focus-visible,.bt-p-root label:focus-visible,.bt-p-root [tabindex]:focus-visible{outline:2px solid ' + C.brand + ';outline-offset:2px}',
          '@keyframes bt-p-toast-in{from{opacity:0;transform:translateY(-6px)}to{opacity:1;transform:translateY(0)}}',
          '@media (prefers-reduced-motion: no-preference){.bt-p-toast{animation:bt-p-toast-in .14s ease-out}}',
          '@media (prefers-reduced-motion: reduce){.bt-p-root,.bt-p-root *{transition:none !important;animation:none !important;scroll-behavior:auto !important}}',
          // 阶段53：流式更新胶囊与吸底回顶按钮改为玻璃浮层（Toast 保持实底以确保语义小字对比度）。
          '.bt-p-top{position:sticky;bottom:var(--bt-dock-clear);align-self:flex-end;z-index:20;margin-top:12px;border:1px solid color-mix(in srgb,var(--bt-accent) 40%,var(--dsw-alias-border-l1,#e3e6ea));background:linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 82%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));color:' + C.text + ';box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 5px 16px -6px rgba(15,23,42,.28),0 2px 6px rgba(15,23,42,.08);-webkit-backdrop-filter:blur(12px) saturate(1.25);backdrop-filter:blur(12px) saturate(1.25)}',
          '.bt-p-top:hover{border-color:color-mix(in srgb,var(--bt-accent) 55%,var(--dsw-alias-label-primary,#1f2328))}',
          '.bt-p-stream-pill{border:1px solid color-mix(in srgb,var(--bt-accent) 55%,var(--dsw-alias-label-primary,#1f2328));background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 10%,var(--dsw-alias-bg-layer-1,#ffffff)),color-mix(in srgb,var(--bt-accent) 18%,var(--dsw-alias-bg-layer-1,#ffffff)));color:' + C.text + ';box-shadow:inset 0 1px 0 rgba(255,255,255,.55),0 6px 20px -8px color-mix(in srgb,var(--bt-accent) 55%,transparent),0 2px 6px rgba(15,23,42,.12);-webkit-backdrop-filter:blur(14px) saturate(1.25);backdrop-filter:blur(14px) saturate(1.25)}',
          '.bt-p-stream-pill:hover{border-color:color-mix(in srgb,var(--bt-accent) 68%,var(--dsw-alias-label-primary,#1f2328))}',
          // 阶段54：主搜索输入框升级为玻璃搜索栏——accent 折射 + layer-1 84%→94% 半透明渐变 + backdrop blur +
          // 顶部内高光/柔影；焦点以蓝混描边与柔和光圈强调；占位符仍走上面的 C.muted（≥4.5:1）规则。
          '.bt-p-search-input{border:1px solid color-mix(in srgb,var(--bt-accent) 30%,var(--dsw-alias-border-l1,#e3e6ea));border-radius:12px;background:radial-gradient(120% 180% at 6% -30%,color-mix(in srgb,var(--bt-accent) 8%,transparent),transparent 55%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));color:' + C.text + ';-webkit-backdrop-filter:blur(12px) saturate(1.2);backdrop-filter:blur(12px) saturate(1.2);box-shadow:inset 0 1px 0 rgba(255,255,255,.45),0 2px 8px -4px rgba(15,23,42,.16);transition:border-color .16s ease,box-shadow .16s ease,background .16s ease}',
          '.bt-p-search-input:focus{border-color:color-mix(in srgb,var(--bt-accent) 55%,var(--dsw-alias-label-primary,#1f2328));box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 0 0 3px color-mix(in srgb,var(--bt-accent) 16%,transparent),0 2px 8px -4px rgba(15,23,42,.16)}',
          // 阶段63：玻璃搜索栏清空按钮——28px 玻璃圆钮（bt-p-hit 保留触屏热区语义），hover 品牌染色；点击清空并回焦、不提交搜索。
          '.bt-p-search-clear{display:inline-flex;align-items:center;justify-content:center;border:1px solid color-mix(in srgb,var(--dsw-alias-border-l1,#e3e6ea) 72%,transparent);border-radius:999px;background:linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 68%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent));color:' + C.muted + ';box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 1px 2px rgba(15,23,42,.06);transition:background-color .14s ease,border-color .14s ease,color .14s ease,box-shadow .14s ease}' +
            '@media (hover:hover){.bt-p-search-clear:hover{border-color:color-mix(in srgb,var(--bt-accent) 45%,var(--dsw-alias-border-l1,#e3e6ea));background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 8%,var(--dsw-alias-bg-layer-1,#ffffff)),color-mix(in srgb,var(--bt-accent) 14%,var(--dsw-alias-bg-layer-1,#ffffff)));color:' + C.text + ';box-shadow:inset 0 1px 0 rgba(255,255,255,.55),0 2px 6px -2px rgba(15,23,42,.16)}}',
          // 底栏留在插件滚动根内。DOM 仍先读页签再读面板，flex 仅把插槽排到页面末尾。
          // 短页靠 auto 外边距撑到底，长页靠 sticky 贴住可视区，末项可滚到悬层上方。
          '.bt-p-root{display:flex;flex-direction:column;isolation:isolate;--bt-dock-inset:calc(12px + env(safe-area-inset-bottom,0px));--bt-dock-height:62px;--bt-dock-clear:calc(var(--bt-dock-inset) + var(--bt-dock-height) + 16px);scroll-padding-bottom:calc(var(--bt-dock-clear) + var(--bt-float-clear,0px))}',
          '.bt-p-root>*{flex:none;min-width:0}',
          '.bt-p-dock-slot{position:sticky;bottom:var(--bt-dock-inset);z-index:30;order:1;margin:auto -14px var(--bt-dock-inset);padding-top:16px;display:flex;justify-content:center;pointer-events:none;color:' + C.layer + '}',
          '.bt-p-dock-slot>.shaft-dock{flex:none;block-size:var(--sg-height,62px);max-width:calc(100% - 32px);pointer-events:auto}',
          '.bt-p-tab{position:relative;box-sizing:border-box;min-width:0;min-height:40px;cursor:pointer}',
          '@media (prefers-reduced-motion: reduce){.bt-p-tab{transition:none !important}}',
          // 面板切换不额外改变亮度；选中态由单一底栏透镜表示。
          '@keyframes bt-p-panel-in{from{transform:translateY(4px)}to{transform:none}}' +
          '@media (prefers-reduced-motion: no-preference){.bt-p-tabpanel{animation:bt-p-panel-in .16s ease-out}}',
          // 阶段51：顶栏辅助按钮（源设置 / 主页）与玻璃主导航统一材质——磨砂玻璃药丸、顶部内高光、柔和投影；
          // 源设置展开时以 aria-expanded="true" 呈现蓝染玻璃选中态；hover 无需 !important，文字统一 label-primary。
          '.bt-p-headbtn{position:relative;display:inline-flex;align-items:center;justify-content:center;gap:4px;box-sizing:border-box;min-height:32px;padding:5px 11px;border-radius:11px;border:1px solid color-mix(in srgb,var(--dsw-alias-border-l1,#e3e6ea) 82%,transparent);background:linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 82%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));color:' + C.text + ';font-size:12px;line-height:18px;font-weight:500;cursor:pointer;white-space:nowrap;-webkit-backdrop-filter:blur(12px) saturate(1.25);backdrop-filter:blur(12px) saturate(1.25);box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 2px 8px -4px rgba(15,23,42,.22);transition:background .16s ease,border-color .16s ease,color .16s ease,box-shadow .16s ease,transform .1s ease,filter .16s ease}',
          '.bt-p-headbtn:hover{border-color:color-mix(in srgb,var(--bt-accent) 42%,var(--dsw-alias-border-l1,#e3e6ea));background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 7%,var(--dsw-alias-bg-layer-1,#ffffff)),color-mix(in srgb,var(--bt-accent) 12%,var(--dsw-alias-bg-layer-1,#ffffff)));color:' + C.text + ';box-shadow:inset 0 1px 0 rgba(255,255,255,.55),0 4px 12px -5px color-mix(in srgb,var(--bt-accent) 42%,transparent),0 1px 3px rgba(15,23,42,.08)}',
          '.bt-p-headbtn:active{transform:translateY(1px)}',
          '.bt-p-headbtn[aria-expanded="true"]{border-color:color-mix(in srgb,var(--bt-accent) 50%,var(--dsw-alias-label-primary,#1f2328));background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 10%,var(--dsw-alias-bg-layer-1,#ffffff)),color-mix(in srgb,var(--bt-accent) 18%,var(--dsw-alias-bg-layer-1,#ffffff)));color:' + C.text + ';font-weight:600;box-shadow:inset 0 1px 0 rgba(255,255,255,.55),0 3px 10px -5px color-mix(in srgb,var(--bt-accent) 50%,transparent),0 1px 3px rgba(15,23,42,.08)}',
          '.bt-p-headbtn[aria-expanded="true"]:hover{filter:brightness(1.03)}',
          `
          .bt-p-root{--bt-accent:var(--bt-tone-light);--bt-on-accent:#fff;--bt-look-ink:var(--bt-accent)}
          .bt-p-root[data-bt-dark="true"]{--bt-accent:var(--bt-tone-dark);--bt-on-accent:#111827}
          .bt-p-root[data-bt-accent="custom"]{--bt-accent:var(--bt-picked);--bt-on-accent:var(--bt-picked-on);--bt-look-ink:var(--bt-picked-light)}
          .bt-p-root[data-bt-accent="custom"][data-bt-dark="true"]{--bt-look-ink:var(--bt-picked-dark)}
          .bt-p-root input:is([type=checkbox],[type=range],[type=radio]){accent-color:var(--bt-accent)}
          .bt-p-root[data-bt-panel-gradient="off"] :is(.bt-p-settings,.bt-p-home,.bt-p-workbar,.bt-p-filterbar,.bt-p-sourcebar,.bt-p-healthpanel,.bt-p-stats,.bt-p-tagpanel,.bt-p-favbar,.bt-p-bulkbar,.bt-p-search-input,.bt-p-pager){
            background-image:none;background-color:${C.layer}
          }
          .bt-p-root[data-bt-fav-pending]{--bt-dock-clear:calc(var(--bt-dock-inset) + var(--bt-dock-height) + 16px + var(--bt-retry-clear,0px))}
          .bt-p-fav-retry{position:sticky;bottom:calc(var(--bt-dock-inset) + var(--bt-dock-height) + 16px);z-index:27;
            display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin-top:10px;padding:10px 12px;
            border:1px solid ${C.borderStrong};border-radius:14px;background:${C.layer};color:${C.text};
            font-size:12px;line-height:1.45;box-shadow:0 4px 16px rgba(15,23,42,.14)}
          .bt-p-fav-retry>div:first-child{flex:1 1 160px;min-width:0}
          .bt-p-fav-retry strong{color:${C.errText};display:block}
          .bt-p-fav-retry bdi{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
          .bt-p-fav-retry>div:last-child{display:flex;gap:8px;flex-wrap:wrap;margin-left:auto}
          .bt-p-fav-retry button{min-height:38px;border-radius:10px;border:1px solid ${C.borderStrong};
            cursor:pointer;background:${C.layer};color:${C.text};font:inherit;font-weight:600;padding:5px 12px}
          .bt-p-fav-retry button:first-child{background:${brandFill};border-color:transparent;color:${C.onBrand}}
          .bt-p-root[data-bt-fav-pending="clear"] .bt-p-fav-retry button:first-child{background:${C.err};color:${HOST_COLORS.onBrand}}
          @media(pointer:coarse){.bt-p-fav-retry button{min-height:44px}}
          @media(forced-colors:active){.bt-p-fav-retry button:first-child{border-color:ButtonText}}
          .bt-p-heading,.bt-p-head-actions,.bt-p-look-heading,.bt-p-look-reset{display:flex;align-items:center;flex-wrap:wrap;gap:6px}
          .bt-p-heading,.bt-p-look-heading{justify-content:space-between;gap:8px;margin-bottom:10px}
          .bt-p-heading h2,.bt-p-head-actions .bt-p-headbtn{white-space:nowrap}
          .bt-p-head-actions{max-width:100%}
          .bt-p-root[data-bt-bars="shown"]{scroll-padding-top:var(--bt-head-clear,0px)}
          .bt-p-root:not([data-bt-bars="off"]) :is(.bt-p-search-row,.bt-p-favbar){position:sticky;top:0;z-index:25}
          .bt-p-root:not([data-bt-bars="off"]) .bt-p-favbar{max-height:var(--bt-habit-limit,35vh);
            box-sizing:border-box;overflow:auto;box-shadow:0 -14px 0 0 ${C.layer},0 3px 12px rgba(15,23,42,.08)}
          .bt-p-root:not([data-bt-bars="off"]) .bt-p-search-row{
            background:${C.layer};box-shadow:0 -14px 0 0 ${C.layer},0 6px 0 0 ${C.layer}}
          .bt-p-root[data-bt-bars="hidden"] :is(.bt-p-search-row,.bt-p-favbar),
          .bt-p-root[data-bt-bars="hidden"]>.bt-p-dock-slot>.shaft-dock{visibility:hidden;pointer-events:none;opacity:0}
          .bt-p-restore-bars{pointer-events:auto;position:absolute;bottom:0;display:flex;align-items:center;justify-content:center;
            min-height:38px;gap:6px;border-radius:24px;font-size:12px;font-weight:600;line-height:1.4;
            padding:6px 14px;cursor:pointer;background:${C.layer};border:1px solid ${C.borderStrong};color:${C.brand};
            box-shadow:0 3px 12px rgba(15,23,42,.14)}
          .bt-p-restore-bars::before{content:"";width:6px;height:6px;border:solid currentColor;
            border-width:2px 2px 0 0;transform:rotate(-45deg);margin-top:3px}
          .bt-p-root[data-bt-bars="hidden"]>.bt-p-top{bottom:calc(var(--bt-dock-inset) + 4px)}
          .bt-p-root[data-bt-bars="hidden"]:has(>.bt-p-top) .bt-p-restore-bars{left:clamp(14px,50% - 52px,100% - 206px)}
          @media(pointer:coarse){.bt-p-restore-bars{min-height:44px}}
          @media(prefers-reduced-motion:no-preference){
            .bt-p-root:not([data-bt-bars="off"]) :is(.bt-p-search-row,.bt-p-favbar),
            .bt-p-root:not([data-bt-bars="off"])>.bt-p-dock-slot>.shaft-dock{transition:opacity .16s ease-out,translate .16s ease-out}
            .bt-p-root[data-bt-bars="hidden"] :is(.bt-p-search-row,.bt-p-favbar){translate:0 -8px}
            .bt-p-root[data-bt-bars="hidden"]>.bt-p-dock-slot>.shaft-dock{translate:0 8px}
          }
          .bt-p-look-trigger{font-size:12px;cursor:pointer}
          .bt-p-look-trigger::before{content:"";display:block;width:11px;aspect-ratio:1;border-radius:50%;background:var(--bt-look-ink);box-shadow:inset 0 0 0 2px #ffffff45}
          .bt-p-look{container-type:inline-size;min-width:0;padding:10px 12px;margin:0 0 12px;color:${C.text};font-size:13px;overflow-wrap:anywhere}
          .bt-p-look-heading{font-size:14px;margin-bottom:6px}
          .bt-p-look-heading button{cursor:pointer;padding:0;background:transparent;border:0;color:${C.text};font-size:15px;min-width:32px;min-height:32px}
          .bt-p-look-card{background:${C.layer};border:1px solid color-mix(in srgb,var(--bt-accent) 16%,${C.border});border-radius:12px;padding:10px 11px;margin-bottom:8px}
          .bt-p-palette+.bt-p-look-switch{margin-top:10px;padding-top:10px;border-top:1px solid ${C.border}}
          .bt-p-swatch{display:inline-block;width:16px;height:16px;box-sizing:border-box;border-radius:50%;
            border:1px solid ${C.borderStrong};vertical-align:middle;margin-right:6px;flex:none}
          #bt-color-panel{border-top:1px solid ${C.border};padding-top:10px;margin-top:10px}
          #bt-color-panel button,#bt-color-panel input[type=text]{box-sizing:border-box;min-width:0;max-width:100%;
            min-height:38px;padding:6px 9px;border-radius:9px;border:1px solid ${C.borderStrong};background:${C.layer};
            color:${C.text};font-size:12.5px;font-weight:500}
          #bt-color-panel button{cursor:pointer}
          #bt-color-panel button:is(:disabled,[aria-disabled=true]){cursor:default;color:${C.muted}}
          #bt-color-panel input[type=text]{width:100%;font:600 13px ui-monospace,monospace;letter-spacing:.02em}
          #bt-color-panel input[aria-invalid=true]{border-color:${C.errText}}
          .bt-p-color-value,.bt-p-color-actions{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
          .bt-p-color-value{margin-bottom:8px}
          .bt-p-color-value input{flex:1 1 94px}
          .bt-p-color-value button{flex:1 1 82px}
          .bt-p-color-channel{display:grid;grid-template-columns:1fr auto;font-size:12.5px;align-items:center;line-height:1.45}
          .bt-p-color-channel span+span{font-variant-numeric:tabular-nums;color:${C.muted}}
          .bt-p-color-channel input[type=range]{appearance:none;grid-column:1/-1;min-width:0;width:100%;height:34px;margin:0;
            cursor:pointer;background:transparent;touch-action:pan-y}
          .bt-p-color-channel input::-webkit-slider-runnable-track{height:10px;background:var(--bt-track);border-radius:8px;
            box-shadow:inset 0 0 0 1px #8886}
          .bt-p-color-channel input::-webkit-slider-thumb{appearance:none;margin-top:-5px;width:20px;height:20px;
            border-radius:50%;background:white;border:2px solid #27272a;box-shadow:0 1px 3px #0004,inset 0 0 0 2px white}
          .bt-p-color-channel input::-moz-range-track{height:10px;background:var(--bt-track);border-radius:8px}
          .bt-p-color-channel input::-moz-range-thumb{width:16px;height:16px;border-radius:50%;background:white;border:2px solid #27272a}
          .bt-p-color-actions{padding-top:9px;border-top:1px solid ${C.border};font-size:12px}
          .bt-p-color-list{display:grid;gap:7px;grid-template-columns:repeat(auto-fit,minmax(min(100%,132px),1fr));
            max-height:206px;overflow:auto;overscroll-behavior:contain;margin-top:6px;padding:4px}
          .bt-p-color-list>div{display:flex;min-width:0}
          #bt-color-panel .bt-p-color-list button:first-child{flex:auto;border-radius:9px 0 0 9px;padding-inline:5px;
            font-family:ui-monospace,monospace;font-size:12px;overflow-wrap:anywhere}
          #bt-color-panel .bt-p-color-list button[aria-pressed=true]{border-color:var(--bt-look-ink);box-shadow:inset 0 0 0 1px var(--bt-look-ink)}
          #bt-color-panel .bt-p-color-list button+button{flex:0 0 36px;font-size:17px;border-radius:0 9px 9px 0;border-left:0}
          @media(forced-colors:active){.bt-p-color-channel input[type=range]{appearance:auto}
            .bt-p-swatch{forced-color-adjust:none;border-color:CanvasText}}
          .bt-p-look-description{display:block;font-size:12px;line-height:1.45;margin-top:3px;color:${C.muted};font-variant-numeric:tabular-nums}
          .bt-p-look-card .bt-p-frost{margin:8px 0 0;padding:8px 0 0;border-bottom:none}
          .bt-p-look-options{display:flex;flex-wrap:wrap;gap:6px}
          .bt-p-look-options button,.bt-p-look-reset button,.bt-p-look-reset-button{
            display:inline-flex;align-items:center;justify-content:center;gap:5px;min-height:38px;box-sizing:border-box;
            font-size:12px;font-weight:500;line-height:1.35;padding:6px 7px;cursor:pointer;color:${C.text};border-radius:11px;
            background:${C.layer};border:1px solid ${C.borderStrong};white-space:normal}
          .bt-p-look-options button{flex:1 0 68px;white-space:nowrap}
          .bt-p-look-options button[aria-pressed="true"]{border-color:var(--bt-look-ink);box-shadow:inset 0 0 0 1px var(--bt-look-ink);
            background:color-mix(in srgb,var(--bt-look-ink) 7%,${C.layer});font-weight:600}
          .bt-p-palette{margin-top:10px;display:grid;grid-template-columns:repeat(3,minmax(0,1fr))}
          @container (min-width:32rem){.bt-p-palette{grid-template-columns:repeat(6,minmax(0,1fr))}}
          @container (max-width:15rem){.bt-p-palette{grid-template-columns:repeat(2,minmax(0,1fr))}}
          .bt-p-palette button{padding-inline:6px}
          .bt-p-grid-measure{position:absolute;inset:0 auto auto 0;visibility:hidden;pointer-events:none;
            width:max(156px,10rem,10em);max-width:100%;height:1px;font-size:inherit}
          .bt-p-layout{padding-block:4px 10px}
          .bt-p-layout>button{width:100%;min-height:40px;display:flex;align-items:center;justify-content:space-between;
            cursor:pointer;border:0;padding:0 4px 0 0;border-radius:5px;background:transparent;
            color:${C.text};font:inherit;font-weight:600}
          .bt-p-layout>button::after{content:"";width:7px;height:7px;border:solid var(--bt-look-ink);
            border-width:0 2px 2px 0;transform:rotate(45deg);margin:0 3px 3px}
          .bt-p-layout>button[aria-expanded="true"]::after{transform:rotate(225deg);margin:3px 3px 0}
          .bt-p-layout>.bt-p-look-description{margin-top:0}
          #bt-browse-panel>.bt-p-look-switch,.bt-p-browse-sort{border-top:1px solid ${C.border};margin-top:9px;padding-top:10px}
          .bt-p-browse-sort{display:flex;flex-wrap:wrap;gap:6px;align-items:center;justify-content:space-between;font-weight:600}
          .bt-p-browse-sort select{border:1px solid ${C.borderStrong};border-radius:9px;min-height:38px;
            padding:5px 9px;background:${C.layer};color:${C.text};font:inherit;max-width:100%;cursor:pointer}
          .bt-p-layout-page{border-top:1px solid ${C.border};margin-top:9px;padding-top:10px}
          .bt-p-layout-page .bt-p-look-options{margin-top:7px}
          .bt-p-layout-page .bt-p-layout-count button{min-width:0;flex:1 0 44px;padding-inline:4px}
          .bt-p-layout-page .bt-p-look-description:empty{margin:0}
          .bt-p-layout-note{font-size:12px;line-height:1.5;color:${C.muted};margin:2px 0 8px}
          .bt-p-items[data-layout="grid"]{margin-bottom:9px}
          .bt-p-items>.bt-p-card{min-width:0;overflow-wrap:anywhere}
          .bt-p-item-title>a{white-space:normal;overflow-wrap:anywhere}
          .bt-p-actions>*{max-width:100%}
          .bt-p-items[data-layout="grid"] .bt-p-actions>*{min-height:30px}
          @media(pointer:coarse){
            .bt-p-items[data-layout="grid"] .bt-p-actions>*{min-width:40px;min-height:44px}
            .bt-p-items[data-layout="grid"] input[type=checkbox]{width:24px;height:24px}
            .bt-p-layout>button,.bt-p-browse-sort select{min-height:44px}
          }
          .bt-p-look-dot{display:inline-grid;place-items:center;width:15px;height:15px;border-radius:50%;background:var(--tone-light);color:var(--bt-on-accent);font-size:11px;font-weight:800;line-height:1}
          .bt-p-root[data-bt-dark="true"] .bt-p-look-dot{background:var(--tone-dark)}
          .bt-p-look-reset{justify-content:flex-end;font-size:12.5px;line-height:1.6}
          .bt-p-look-reset>div{width:100%}
          .bt-p-look-reset button{padding-inline:13px}
          .bt-p-look-reset button:last-child{background:${brandFill};color:${C.onBrand};border-color:transparent}
          .bt-p-look-reset-button{width:100%;background:transparent;border-color:transparent}
          @media(hover:hover){.bt-p-look-options button:hover,.bt-p-look-reset-button:hover{border-color:var(--bt-look-ink)}}
          @media(pointer:coarse){.bt-p-look-options button,.bt-p-look-reset button,.bt-p-look-reset-button,.bt-p-look-heading button{min-height:44px}}
          @media(forced-colors:active){.bt-p-look-options button[aria-pressed="true"]{border:2px solid Highlight}.bt-p-look-dot{border:1px solid ButtonText}}
          `,
          '.bt-p-frost{padding:6px 0;margin:0 0 12px;border-block:1px solid ' + C.border + '}' +
            '.bt-p-look-switch{display:flex;align-items:center;justify-content:space-between;gap:8px;width:100%;min-height:44px;text-align:left;white-space:normal;cursor:pointer;color:' + C.text + ';background:transparent;border:0;padding:2px 0;font-size:13px}' +
            '.bt-p-frost-track{box-sizing:border-box;flex:0 0 38px;border-radius:12px;padding:3px;background:' + C.muted + '}' +
            '.bt-p-frost-track::after{content:"";display:block;width:16px;height:16px;border-radius:50%;background:' + C.layer + '}' +
            '.bt-p-look-switch[aria-checked="true"] .bt-p-frost-track{background:' + brandFill + '}' +
            '.bt-p-look-switch[aria-checked="true"] .bt-p-frost-track::after{transform:translateX(16px);background:' + C.onBrand + '}' +
            '.bt-p-frost input{display:block;width:100%;min-width:0;box-sizing:border-box;margin:0;height:44px;cursor:pointer;accent-color:' + C.brand + '}' +
            '@media (prefers-reduced-motion:no-preference){.bt-p-frost-track::after{transition:transform .15s ease}}' +
            '@media (forced-colors:active){.bt-p-frost-track{forced-color-adjust:none;background:CanvasText!important}.bt-p-frost-track::after{background:Canvas!important}}',
          // 阶段52：源设置弹层升级为玻璃面板——蓝/青折射底纹 + 主题自适应半透明渐变 + backdrop blur +
          // 顶部内高光与柔影；保留 tabIndex=-1 可编程聚焦与全局 focus-visible，内部控件/对比度不变。
          '.bt-p-settings{position:relative;border-radius:16px;border:1px solid color-mix(in srgb,var(--bt-accent) 36%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(130% 160% at 8% -20%,color-mix(in srgb,var(--bt-accent) 12%,transparent),transparent 55%),radial-gradient(90% 120% at 98% 120%,color-mix(in srgb,var(--bt-accent) 7%,transparent),transparent 60%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(18px) saturate(1.3);backdrop-filter:blur(18px) saturate(1.3);box-shadow:inset 0 1px 0 rgba(255,255,255,.55),inset 0 -1px 0 rgba(0,0,0,.05),0 10px 28px -14px rgba(15,23,42,.35),0 2px 8px rgba(15,23,42,.08)}',
          // 阶段56：首页最近搜索区升级为静态玻璃信息面板——蓝 10% / 青 5% 折射底纹 + layer-1 82%→93% 半透明渐变 +
          // blur(16px) saturate(1.3) + 顶部内高光/柔影；最近搜索胶囊（bt-p-histpill）与收藏标签胶囊（bt-p-favpill，
          // 星色 14% 径向折射）为玻璃药丸，保留原 padding/圆角/触控热区。首页不在浮层录制范围，仅使用静态背景模糊。
          '.bt-p-home{position:relative;margin:4px 0 10px;padding:14px 15px;border-radius:16px;border:1px solid color-mix(in srgb,var(--bt-accent) 30%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(130% 160% at 8% -20%,color-mix(in srgb,var(--bt-accent) 10%,transparent),transparent 55%),radial-gradient(90% 130% at 98% 120%,color-mix(in srgb,var(--bt-accent) 5%,transparent),transparent 60%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 82%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 93%,transparent));-webkit-backdrop-filter:blur(16px) saturate(1.3);backdrop-filter:blur(16px) saturate(1.3);box-shadow:inset 0 1px 0 rgba(255,255,255,.55),inset 0 -1px 0 rgba(0,0,0,.05),0 8px 24px -14px rgba(15,23,42,.30),0 2px 6px rgba(15,23,42,.06)}',
          '.bt-p-histpill{display:inline-flex;align-items:center;gap:2px;padding:0 4px 0 10px;border-radius:999px;border:1px solid color-mix(in srgb,var(--bt-accent) 28%,var(--dsw-alias-border-l1,#e3e6ea));background:linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(10px) saturate(1.2);backdrop-filter:blur(10px) saturate(1.2);box-shadow:inset 0 1px 0 rgba(255,255,255,.45),0 1px 4px -2px rgba(15,23,42,.16);transition:border-color .14s ease,background .14s ease}',
          '@media (hover:hover){.bt-p-histpill:hover{border-color:color-mix(in srgb,var(--bt-accent) 50%,var(--dsw-alias-border-l1,#e3e6ea));background:linear-gradient(180deg,color-mix(in srgb,var(--bt-accent) 6%,var(--dsw-alias-bg-layer-1,#ffffff)),color-mix(in srgb,var(--bt-accent) 10%,var(--dsw-alias-bg-layer-1,#ffffff)))}}',
          '.bt-p-favpill{display:inline-flex;align-items:center;gap:2px;padding:0 4px 0 10px;border-radius:999px;border:1px solid color-mix(in srgb,#f5a623 45%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 10% -30%,color-mix(in srgb,#f5a623 14%,transparent),transparent 60%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(10px) saturate(1.2);backdrop-filter:blur(10px) saturate(1.2);box-shadow:inset 0 1px 0 rgba(255,255,255,.45),0 1px 4px -2px rgba(15,23,42,.16);transition:border-color .14s ease,background .14s ease}',
          '@media (hover:hover){.bt-p-favpill:hover{border-color:color-mix(in srgb,#f5a623 65%,var(--dsw-alias-border-l1,#e3e6ea))}}',
          // 阶段57：历史页收藏标签面板与收藏页筛选/操作工具条玻璃化，与首页信息面板/桌面端收藏工具条同一材质语言。
          '.bt-p-tagpanel{position:relative;padding:9px 11px;margin-bottom:12px;border-radius:14px;border:1px solid color-mix(in srgb,var(--bt-accent) 28%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 6% -25%,color-mix(in srgb,var(--bt-accent) 8%,transparent),transparent 55%),radial-gradient(90% 130% at 98% 130%,color-mix(in srgb,var(--bt-accent) 4%,transparent),transparent 60%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 82%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 93%,transparent));-webkit-backdrop-filter:blur(16px) saturate(1.3);backdrop-filter:blur(16px) saturate(1.3);box-shadow:inset 0 1px 0 rgba(255,255,255,.55),inset 0 -1px 0 rgba(0,0,0,.05),0 8px 24px -14px rgba(15,23,42,.28),0 2px 6px rgba(15,23,42,.06)}',
          '.bt-p-favbar{display:flex;flex-wrap:wrap;gap:6px;align-items:center;justify-content:space-between;margin-bottom:10px;padding:8px 9px;border-radius:14px;border:1px solid color-mix(in srgb,var(--bt-accent) 26%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 5% -25%,color-mix(in srgb,var(--bt-accent) 8%,transparent),transparent 55%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(14px) saturate(1.28);backdrop-filter:blur(14px) saturate(1.28);box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 6px 18px -12px rgba(15,23,42,.24),0 1px 3px rgba(15,23,42,.05)}',
          // 阶段67：搜索结果二级筛选/快捷操作工具区玻璃化——与收藏工具条/历史标签面板同一材质（accent 8% 折射 + layer-1 84%→94% +
          // blur(14px) saturate(1.28) + 内高光/柔影，14px 圆角）；内部输入/下拉/按钮/快捷 chip 保持各自实底控件与全部行为。
          '.bt-p-filterbar{position:relative;margin-bottom:10px;padding:9px 10px;border-radius:14px;border:1px solid color-mix(in srgb,var(--bt-accent) 26%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 5% -25%,color-mix(in srgb,var(--bt-accent) 8%,transparent),transparent 55%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(14px) saturate(1.28);backdrop-filter:blur(14px) saturate(1.28);box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 6px 18px -12px rgba(15,23,42,.24),0 1px 3px rgba(15,23,42,.05)}',
          // 阶段69：常驻来源/控制工具条玻璃化——与筛选工具条/收藏工具条同一材质（accent 8% 折射 + layer-1 84%→94% + blur(14px) saturate(1.28) +
          // 26% 混色边框 + 14px 圆角 + 9px 10px 内边距 + 10px 下边距 + 内高光/柔影）；内部 23 个来源芯片、排序/筛选/视图控件与折叠抽屉实底与行为全部保留。
          '.bt-p-workbar{position:relative;margin-bottom:10px;padding:9px 10px;border-radius:14px;border:1px solid color-mix(in srgb,var(--bt-accent) 26%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 5% -25%,color-mix(in srgb,var(--bt-accent) 8%,transparent),transparent 55%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(14px) saturate(1.28);backdrop-filter:blur(14px) saturate(1.28);box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 6px 18px -12px rgba(15,23,42,.24),0 1px 3px rgba(15,23,42,.05)}',
          // 阶段70：吸底批量操作栏玻璃化——品牌 45% 混边 + 10% 品牌径向折射 + layer-1 84%→94% 渐变 + blur(14px) saturate(1.28) +
          // 14px 圆角 + 9px 12px 内边距 + 上向投影/内高光；内部「已选 N 项」统计、复制全部磁力/批量收藏/清空按钮实底与行为全部保留。
          '.bt-p-bulkbar{position:sticky;bottom:var(--bt-dock-clear);z-index:20;margin-top:12px;padding:9px 12px;border-radius:14px;border:1px solid color-mix(in srgb,var(--bt-accent) 45%,var(--dsw-alias-border-l1,#e3e6ea));background:radial-gradient(120% 160% at 5% -25%,color-mix(in srgb,var(--bt-accent) 10%,transparent),transparent 55%),linear-gradient(180deg,color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 84%,transparent),color-mix(in srgb,var(--dsw-alias-bg-layer-1,#ffffff) 94%,transparent));-webkit-backdrop-filter:blur(14px) saturate(1.28);backdrop-filter:blur(14px) saturate(1.28);box-shadow:inset 0 1px 0 rgba(255,255,255,.5),0 -2px 12px rgba(15,23,42,.12),0 1px 3px rgba(15,23,42,.05);display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:8px}',
          // 阶段70：批量操作栏出现时隐藏右下角悬浮「↑ 顶部」按钮，避免与粘底批量栏重叠（清空选择后批量栏卸载，回顶按钮按 showBackTop 自然恢复）。
          '.bt-p-root:has(.bt-p-bulkbar) .bt-p-top{display:none}',
          // 阶段70：回退提示条升级为暖色玻璃纸面（不透明 layer-1 底 + 6% 琥珀折射 + layer-1 94%→98% 渐变 + 32% 琥珀混边 + 10px 圆角 +
          // 内高光/柔影，无 backdrop-filter）；保持 margin-bottom 8 / padding 6px 10px / 12px 字号与 warnText 文字色，提示文案不变。
          '.bt-p-fallbacknote{margin-bottom:8px;padding:6px 10px;border:1px solid color-mix(in srgb,#d97706 32%,' + C.border + ');border-radius:10px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,#d97706 6%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05);color:' + C.warnText + ';font-size:12px}',
          // 阶段71：设置面板内「测试全部源连通性」结果卡升级为轻量玻璃纸面（不透明 layer-1 底 + 3% 品牌折射 + layer-1 94%→98% 渐变 +
          // 84% 混色边框 + 10px 圆角 + 内高光/柔影，无 backdrop-filter）；保持 margin-top 8 / padding 8 / 11.5px 字号，逐源结果行保留。
          '.bt-p-healthpanel{margin-top:8px;padding:8px;border:1px solid color-mix(in srgb,' + C.border + ' 84%,transparent);border-radius:10px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,var(--bt-accent) 3%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05);font-size:11.5px}',
          // 阶段71：部分来源超时提示升级为暖色玻璃纸条（不透明 layer-1 底 + 6% 琥珀折射 + layer-1 94%→98% 渐变 + 32% 琥珀混边 +
          // 8px 圆角 + 内高光/柔影，无 backdrop-filter）；保持 margin-bottom 6 / padding 5px 8px / 11.5px 字号/1.5 行高/warnText 与换行规则。
          '.bt-p-healthwarn{margin-bottom:6px;padding:5px 8px;border:1px solid color-mix(in srgb,#d97706 32%,' + C.border + ');border-radius:8px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,#d97706 6%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05);color:' + C.warnText + ';font-size:11.5px;line-height:1.5;white-space:normal;overflow-wrap:anywhere;word-break:break-word}',
          // 阶段68：结果统计行与来源状态摘要升级为轻量玻璃纸面（不透明 layer-1 底 + 3% 品牌折射 + layer-1 94%→98% 渐变 +
          // 84% 混色边框 + 12px 圆角 + 内高光/柔影，无 backdrop-filter）；内部全选/反选按钮、来源徽标、进度条与重试按钮保留各自实底与行为。
          '.bt-p-stats{display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:6px;font-size:12px;color:' + C.muted + ';margin-bottom:8px;padding:6px 10px;border:1px solid color-mix(in srgb,' + C.border + ' 84%,transparent);border-radius:12px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,var(--bt-accent) 3%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05)}',
          '.bt-p-sourcebar{margin-bottom:8px;padding:8px 10px;border:1px solid color-mix(in srgb,' + C.border + ' 84%,transparent);border-radius:12px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,var(--bt-accent) 3%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05)}',
          // 小图标按钮（清空 ×、星标、历史删除等）热区：最小 28px（仅放大触控/点击范围，字形不变），
          // 粗指针触控设备再放大到 32px；键盘焦点环由上面的 :focus-visible 规则统一提供。
          '.bt-p-preset-grid{display:grid;grid-template-columns:auto minmax(0,1fr);gap:6px;align-items:center;margin-top:7px}',
          '.bt-p-preset-trigger,.bt-p-presets button{display:inline-flex;align-items:center;justify-content:center;gap:4px;border:1px solid ' + C.border + ';border-radius:999px;padding:4px 9px;font:inherit;font-size:12px;min-height:28px;line-height:1.45;cursor:pointer;color:' + C.text + ';background:' + C.layer + '}',
          '.bt-p-preset-trigger{font-weight:500;color:' + C.text + ';white-space:nowrap}',
          '.bt-p-preset-trigger[aria-expanded=true],.bt-p-presets .bt-p-preset-save:enabled,.bt-p-presets .bt-p-preset-apply[aria-current]{background:' + accentTint(.10) + ';border-color:' + accentTint(.4) + ';font-weight:600}',
          '.bt-p-presets{grid-row:2;grid-column:1/-1;min-width:0;border-top:1px solid ' + C.border + ';padding:9px 2px 0;font-size:12px;line-height:1.55;color:' + C.text + ';overflow-wrap:anywhere}',
          '.bt-p-preset-head{display:flex;align-items:center;gap:6px;flex-wrap:wrap;justify-content:space-between}',
          '.bt-p-presets .bt-p-preset-hint{margin-top:4px;color:' + C.muted + '}',
          '.bt-p-presets button:disabled{cursor:default;color:' + C.muted + '}',
          '.bt-p-presets ul{margin:7px -2px 0;padding:3px;max-height:min(42vh,280px);overflow:auto;list-style:none}',
          '.bt-p-presets li{display:flex;align-items:center;flex-wrap:wrap;gap:6px;margin:0 0 6px}',
          '.bt-p-presets li:last-child{margin-bottom:0}',
          '.bt-p-presets li>span{flex:1 0 100%}',
          '.bt-p-presets .bt-p-preset-apply{display:block;flex:1 1 0;min-width:0;border-radius:10px;text-align:start;white-space:pre-wrap;overflow-wrap:anywhere;padding:7px 10px}',
          '.bt-p-presets .bt-p-preset-danger{color:' + C.errText + ';border-color:' + C.errText + '}',
          '@media (hover:hover){.bt-p-presets button:enabled:hover,.bt-p-preset-trigger:hover{border-color:' + C.brand + '}}',
          '@media (pointer:coarse){.bt-p-preset-trigger,.bt-p-presets button{min-height:44px;min-width:44px}}',
          '.bt-p-hit{display:inline-flex;align-items:center;justify-content:center;box-sizing:border-box;min-width:28px;min-height:28px;padding:0;line-height:1;border-radius:6px;flex:none}',
          '@media (pointer:coarse){.bt-p-hit{min-width:32px;min-height:32px;padding:0}}',
          // 常驻读屏专用 live region：视觉隐藏但保留在可访问性树中（不用 display:none）。
          '.bt-p-sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}',
          // 阶段65：长列表浏览区质感——主滚动容器细圆角滚动条（8px 宽、1px 透明边 + padding-box 形成 6px 圆角滑块；
          // C.muted 32% 随主题自适应，hover 蓝灰混合；仅作用 .bt-p-root，横向工具条仍由 .bt-p-hscroll 隐藏）。
          '.bt-p-root::-webkit-scrollbar{width:8px;height:8px}' +
          '.bt-p-root::-webkit-scrollbar-track{background:transparent}' +
          '.bt-p-root::-webkit-scrollbar-thumb{background-color:color-mix(in srgb,' + C.muted + ' 32%,transparent);border:1px solid transparent;border-radius:999px;background-clip:padding-box}' +
          '.bt-p-root::-webkit-scrollbar-thumb:hover{background-color:color-mix(in srgb,var(--bt-accent) 38%,' + C.muted + ')}' +
          '.bt-p-root::-webkit-scrollbar-corner{background:transparent}',
          // 阶段65：分页条升级为轻量玻璃纸面容器（不透明 layer-1 底 + 3% 品牌折射 + layer-1 94%→98% 渐变 + 内高光/柔影，
          // 无 backdrop-filter）；内部页码/跳转控件保留原实底小按钮、minWidth/键盘/aria-current 行为不变。
          '.bt-p-pager{display:flex;flex-wrap:wrap;gap:5px;align-items:center;justify-content:center;box-sizing:border-box;width:fit-content;max-width:100%;margin:14px auto 8px;padding:7px 9px;border:1px solid color-mix(in srgb,' + C.border + ' 84%,transparent);border-radius:14px;background-color:' + C.layer + ';background-image:radial-gradient(120% 170% at 0% -20%,color-mix(in srgb,var(--bt-accent) 3%,transparent),transparent 46%),linear-gradient(180deg,color-mix(in srgb,' + C.layer + ' 94%,transparent),color-mix(in srgb,' + C.layer + ' 98%,transparent));box-shadow:inset 0 1px 0 rgba(255,255,255,.28),0 1px 2px rgba(15,23,42,.05)}',
          // 阶段58：玻璃可访问性兜底——forced-colors: active（Windows 高对比度等）时改用系统色 Canvas/CanvasText/Highlight、
          // 取消渐变/阴影/模糊，选中/展开/聚焦以 2px/3px Highlight 边框或底色表达，placeholder 用 GrayText。
          // 不支持 backdrop-filter 的内核自动回退为不透明 layer-1 底（保留轻品牌/星色染色），版式/内容/交互不变。
          // 说明：不按 prefers-reduced-transparency 移除装饰性玻璃——实测本机 EnableTransparency=0 时 Chromium 默认报告 reduce，
          // 会直接抹掉产品核心的玻璃视觉；高对比场景已由 forced-colors 兜底。
          '@media (forced-colors: active){' +
            '.bt-p-root .bt-p-top,.bt-p-root .bt-p-stream-pill,.bt-p-root .bt-p-search-input,.bt-p-root .bt-p-headbtn,.bt-p-root .bt-p-settings,.bt-p-root .bt-p-home,.bt-p-root .bt-p-histpill,.bt-p-root .bt-p-favpill,.bt-p-root .bt-p-tagpanel,.bt-p-root .bt-p-favbar,.bt-p-root .bt-p-tab[aria-selected="true"]{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none;-webkit-backdrop-filter:none;backdrop-filter:none}' +
            '.bt-p-root .bt-p-tab[aria-selected="true"],.bt-p-root .bt-p-headbtn[aria-expanded="true"],.bt-p-root .bt-p-stream-pill{border:2px solid Highlight}' +
            '.bt-p-root .bt-p-search-input:focus{border:3px solid Highlight;outline:2px solid Highlight;outline-offset:1px;box-shadow:none}' +
            '.bt-p-root .bt-p-search-clear{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-search-clear:hover{background:Canvas;color:CanvasText;border-color:Highlight}' +
            '.bt-p-root input:not([type="checkbox"]):not([type="radio"]):focus,.bt-p-root select:focus,.bt-p-root textarea:focus{border-width:3px;border-color:Highlight;outline:2px solid Highlight;outline-offset:1px}' +
            '.bt-p-root .bt-p-card{background:Canvas;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-card[data-selected="true"]{border:2px solid Highlight}' +
            '.bt-p-root .bt-p-card::after{display:none}' +
            '.bt-p-root .bt-p-empty:not(.bt-p-empty-mini),.bt-p-root .bt-p-skeleton{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-empty-icon,.bt-p-root .bt-p-empty[data-tone="error"] .bt-p-empty-icon{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-empty-title,.bt-p-root .bt-p-empty[data-tone="error"] .bt-p-empty-title,.bt-p-root .bt-p-empty-desc,.bt-p-root .bt-p-empty-hint{color:CanvasText}' +
            '.bt-p-root .bt-p-skeleton .bt-p-sk-bar{background:GrayText}' +
            '.bt-p-root .bt-p-pager{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-filterbar{background:Canvas;color:CanvasText;border:1px solid CanvasText;-webkit-backdrop-filter:none;backdrop-filter:none;box-shadow:none}' +
            '.bt-p-root .bt-p-workbar{background:Canvas;color:CanvasText;border:1px solid CanvasText;-webkit-backdrop-filter:none;backdrop-filter:none;box-shadow:none}' +
            '.bt-p-root .bt-p-bulkbar{background:Canvas;color:CanvasText;border:1px solid CanvasText;-webkit-backdrop-filter:none;backdrop-filter:none;box-shadow:none}' +
            '.bt-p-root .bt-p-fallbacknote{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-healthpanel{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-healthwarn{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root .bt-p-stats,.bt-p-root .bt-p-sourcebar{background:Canvas;color:CanvasText;border:1px solid CanvasText;box-shadow:none}' +
            '.bt-p-root::-webkit-scrollbar-thumb{background-color:ButtonText;border:1px solid Canvas}' +
            '.bt-p-root::-webkit-scrollbar-track,.bt-p-root::-webkit-scrollbar-corner{background:Canvas}' +
            '.bt-p-root input::placeholder,.bt-p-root textarea::placeholder{color:GrayText}' +
            '.bt-p-root button:focus-visible,.bt-p-root a:focus-visible,.bt-p-root input:focus-visible,.bt-p-root select:focus-visible,.bt-p-root label:focus-visible,.bt-p-root [tabindex]:focus-visible{outline-color:Highlight}' +
          '}',
          '@supports not ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px))){' +
            '.bt-p-root .bt-p-top,.bt-p-root .bt-p-headbtn,.bt-p-root .bt-p-search-input,.bt-p-root .bt-p-settings,.bt-p-root .bt-p-home,.bt-p-root .bt-p-histpill,.bt-p-root .bt-p-tagpanel,.bt-p-root .bt-p-favbar{background:var(--dsw-alias-bg-layer-1,#ffffff)}' +
            '.bt-p-root .bt-p-filterbar{background:var(--dsw-alias-bg-layer-1,#ffffff)}' +
            '.bt-p-root .bt-p-workbar{background:var(--dsw-alias-bg-layer-1,#ffffff)}' +
            '.bt-p-root .bt-p-bulkbar{background:var(--dsw-alias-bg-layer-1,#ffffff)}' +
            '.bt-p-root .bt-p-favpill{background:color-mix(in srgb,#f5a623 10%,var(--dsw-alias-bg-layer-1,#ffffff))}' +
            '.bt-p-root .bt-p-stream-pill,.bt-p-root .bt-p-tab[aria-selected="true"],.bt-p-root .bt-p-headbtn[aria-expanded="true"]{background:color-mix(in srgb,var(--bt-accent) 14%,var(--dsw-alias-bg-layer-1,#ffffff))}' +
            '.bt-p-root .bt-p-histpill:hover,.bt-p-root .bt-p-headbtn:hover{background:color-mix(in srgb,var(--bt-accent) 10%,var(--dsw-alias-bg-layer-1,#ffffff))}' +
          '}',
          `/* SHAFT_STYLE */
  /* Shaft navigation · geometry and ink are shared by the standalone page and the panel. */
  .shaft-dock {
    --sg-height:62px;
    --sg-night:0;
    --sg-halo:rgba(250,251,255,.85);
    --sg-width:252px;
    --sg-surface:var(--card);
    --sg-fg:var(--text);
    --sg-subtle:rgba(26,26,46,.659);
    --sg-accent:var(--accent-dark);
    --sg-scale:1;
    --sg-ink:color-mix(in srgb,var(--sg-accent) 65%,var(--sg-fg));
    --sg-lift:0;
    --sg-shadow:rgba(0,0,0,.105);
    --sg-frost:color-mix(in srgb,var(--sg-surface) 19%,transparent);
    --sg-rim:rgba(255,255,255,.66);
    --sg-low:rgba(38,48,64,.13);
    display:flex; align-items:stretch; padding:3px 6px; gap:0;
    margin:0; box-sizing:border-box; height:var(--sg-height); width:var(--sg-width);
    max-width:calc(100% - 32px); border:0; border-radius:999px;
    background:transparent; overflow:visible; color:var(--sg-fg);
    transform:translate(var(--sg-x,0px),var(--sg-y,0px)) scale(var(--sg-sx,1),var(--sg-scale));
    transform-origin:center; touch-action:none; user-select:none; -webkit-user-select:none;
    -webkit-touch-callout:none; -webkit-tap-highlight-color:transparent;
  }
  .shaft-dock[data-shaft-dark="true"], html[data-theme="dark"] .shaft-dock:not([data-shaft-dark]) {
    --sg-night:1; --sg-halo:rgba(14,17,24,.88); --sg-subtle:rgba(255,255,255,.8); --sg-shadow:rgba(0,0,0,.26); --sg-low:rgba(0,0,0,.42); --sg-rim:rgba(222,238,255,.32);
    --sg-frost:color-mix(in srgb,var(--sg-surface) 32%,transparent);
  }
  @media (prefers-color-scheme:dark) {
    html:not([data-theme="light"]) .shaft-dock:not([data-shaft-dark]) {
      --sg-night:1; --sg-halo:rgba(14,17,24,.88); --sg-subtle:rgba(255,255,255,.8); --sg-shadow:rgba(0,0,0,.26); --sg-low:rgba(0,0,0,.42); --sg-rim:rgba(222,238,255,.32);
      --sg-frost:color-mix(in srgb,var(--sg-surface) 32%,transparent);
    }
  }
  .shaft-dock:not([data-shaft-ready]) { background:var(--sg-surface); box-shadow:0 5px 20px var(--sg-shadow); }
  .shaft-dock > button, .shaft-dock .shaft-mirror {
    display:flex; align-items:center; justify-content:center; flex:1 1 0;
    padding:0; margin:0; min-width:0; height:100%; min-height:0; border:none;
    border-radius:999px; box-sizing:border-box; color:color-mix(in srgb,var(--sg-subtle) 82%,var(--sg-fg));
    font:600 .75rem/1.22 system-ui,"Microsoft YaHei",sans-serif; letter-spacing:0;
    text-align:center; white-space:nowrap; appearance:none; background:none;
  }
  .shaft-dock > button { z-index:2; position:relative; cursor:pointer; outline-offset:0; }
  .shaft-dock > button:is(:hover,:active,:focus-visible,.active,[aria-selected="true"],[aria-current="page"]) {
    box-shadow:none; background:none; transform:none; filter:none; border:none;
  }
  .shaft-dock > button:is(.active,[aria-selected="true"],[aria-current="page"]) { color:var(--sg-ink); }
  .shaft-dock > button:focus-visible { outline:2px solid var(--sg-accent); outline-offset:1px; z-index:5; }
  .shaft-dock .shaft-label {
    display:flex; flex-flow:column nowrap; justify-content:center; align-items:center; gap:2px;
    width:100%; height:100%; min-width:0; box-sizing:border-box; overflow:hidden;
    white-space:nowrap; pointer-events:none;
  }
  .shaft-dock .shaft-label::before {
    content:""; display:block; width:23px; height:23px; flex:none; background:currentColor;
    -webkit-mask:var(--sg-icon) center / contain no-repeat;
    mask:var(--sg-icon) center / contain no-repeat;
  }
  .shaft-dock .shaft-platter, .shaft-dock .shaft-lens {
    display:block; position:absolute; pointer-events:none; box-sizing:border-box;
    border-radius:999px; overflow:hidden;
  }
  .shaft-dock .shaft-platter {
    inset:0; z-index:0; background:var(--sg-surface);
    box-shadow:0 5.5px 14px var(--sg-shadow),0 1px 3px -1px var(--sg-shadow),
      inset 0 .65px 0 var(--sg-rim),inset 0 -.65px 0 var(--sg-low),inset 0 0 0 .5px var(--sg-low);
  }
  .shaft-dock .shaft-lens {
    top:50%; left:0; z-index:3; transform:translate(-50%,-50%);
    background:transparent;
    box-shadow:inset 0 1px 1px var(--sg-rim),inset 0 -1px 1px var(--sg-low);
  }
  .shaft-dock .shaft-lens::before, .shaft-dock .shaft-lens::after {
    content:""; position:absolute; inset:0; pointer-events:none; border-radius:inherit; opacity:var(--sg-lift);
  }
  .shaft-dock .shaft-lens::before {
    background:
      radial-gradient(ellipse 44% 15% at 26% 0%,var(--sg-rim),transparent 96%),
      radial-gradient(ellipse 46% 12% at 76% 100%,var(--sg-rim),transparent 96%);
    box-shadow:inset 0 1px 1px var(--sg-rim),inset 0 -1px 2px var(--sg-rim),inset 0 0 6px var(--sg-low);
  }
  .shaft-dock .shaft-lens::after {
    background:conic-gradient(from 20deg,transparent 0deg,rgba(64,200,255,.46) 24deg,rgba(252,186,94,.36) 30deg,transparent 55deg 100deg,rgba(136,241,214,.44) 120deg,transparent 140deg 178deg,rgba(94,193,244,.42) 202deg,rgba(251,190,104,.38) 210deg,transparent 235deg 286deg,rgba(167,235,255,.58) 300deg,transparent 332deg);
    padding:1.4px; mask:linear-gradient(#000 0 0) content-box,linear-gradient(#000 0 0); mask-composite:exclude;
  }
  .shaft-dock[data-shaft-moving] .shaft-lens {
    box-shadow:0 calc(4px * var(--sg-lift)) calc(12px * var(--sg-lift)) -2px var(--sg-shadow),
      inset 0 1px 1px var(--sg-rim),inset 0 -1px 1px var(--sg-low);
  }
  .shaft-dock .shaft-lens-ink {
    position:absolute; top:50%; left:50%; display:flex; box-sizing:border-box; padding:3px 6px;
    width:var(--sg-full-width); height:var(--sg-height); pointer-events:none;
  }
  .shaft-dock .shaft-mirror { color:var(--sg-ink); }
  .shaft-dock[data-shaft-moving] > button[aria-selected],
  .shaft-dock[data-shaft-moving] > button[aria-current] { color:color-mix(in srgb,var(--sg-subtle) 82%,var(--sg-fg)); }
  .shaft-dock .shaft-platter::after {
    content:""; position:absolute; inset:0; border-radius:inherit; pointer-events:none;
    background:linear-gradient(116deg,var(--sg-rim),transparent 27% 68%,var(--sg-rim));
    padding:.75px; mask:linear-gradient(#000 0 0) content-box,linear-gradient(#000 0 0); mask-composite:exclude;
  }
  .shaft-mirror .shaft-label::after { content:attr(data-title); }
  @supports (backdrop-filter:blur(1px)) or (-webkit-backdrop-filter:blur(1px)) {
    .shaft-dock .shaft-platter {
      background:linear-gradient(158deg,rgba(249,253,255,.12),transparent 45%,rgba(181,215,240,.07)),var(--sg-frost);
      -webkit-backdrop-filter:saturate(1.24) blur(var(--bt-frost-radius,4.5px));
      backdrop-filter:var(--sg-refraction,saturate(1.24) blur(var(--bt-frost-radius,4.5px)));
    }
    .shaft-dock[data-shaft-moving] .shaft-lens {
      -webkit-backdrop-filter:saturate(1.3) blur(var(--bt-lens-radius,2px));
      backdrop-filter:var(--sg-optics,saturate(1.3) blur(var(--bt-lens-radius,2px)));
    }
  }
  .shaft-dock[data-shaft-optics] .shaft-platter {
    background:transparent;
    box-shadow:0 5.5px 14px var(--sg-shadow),inset 0 .55px 0 var(--sg-rim),inset 0 -.55px 0 var(--sg-rim);
  }
  .shaft-dock[data-shaft-optics] .shaft-label { text-shadow:0 0 1.5px var(--sg-halo); }
  .shaft-dock[data-bt-glass="off"] .shaft-platter {
    background:var(--sg-surface); border:1px solid var(--sg-low); box-shadow:0 3px 10px var(--sg-shadow);
    -webkit-backdrop-filter:none; backdrop-filter:none;
  }
  .shaft-dock[data-bt-glass="off"] .shaft-lens { display:none; -webkit-backdrop-filter:none; backdrop-filter:none; }
  .shaft-dock[data-bt-glass="off"] .shaft-label { clip-path:none; }
  .shaft-dock[data-bt-glass="off"] button[aria-selected="true"] .shaft-label { font-weight:700; color:var(--bt-look-ink); }
  @media (prefers-reduced-motion:reduce), (forced-colors:active) {
    .shaft-dock, .shaft-dock > button { transition:none !important; transform:none !important; }
  }
  @media (forced-colors:active) {
    .shaft-dock .shaft-platter { background:Canvas; border:1px solid CanvasText; backdrop-filter:none; }
    .shaft-dock .shaft-lens { display:none; }
    .shaft-dock > button .shaft-label { clip-path:none !important; }
    .shaft-dock > button { color:ButtonText; }
    .shaft-dock > button:is(.active,[aria-selected="true"],[aria-current="page"]) { color:CanvasText; background:Canvas; border:2px solid Highlight; }
    .shaft-dock > button:focus-visible { outline:2px dashed Highlight; }
    .shaft-dock .shaft-label::before { forced-color-adjust:none; color:CanvasText; }
  }
  /* END_SHAFT_STYLE */`,
        ].join('\n')),

        // 常驻 live region：视觉隐藏但始终在 DOM 中，首次出现的 Toast / 新结果摘要都能被读屏播报；
        // Toast 与胶囊本身不再挂 aria-live，避免其可访问名变化导致重复播报。
        h('div', {
          id: LIVE_REGION_ID,
          role: 'status',
          'aria-live': 'polite',
          'aria-atomic': 'true',
          className: 'bt-p-sr-only',
          style: { position: 'absolute', width: 1, height: 1, padding: 0, margin: -1, overflow: 'hidden', clip: 'rect(0 0 0 0)', whiteSpace: 'nowrap', border: 0 },
        }, liveText),

        // Toast / 流式更新胶囊悬浮层：零高度 sticky 包裹层 + 居中 pill，移出文档流，出现时不推动页面、滚动到任意位置都可见。
        // 两者同时在时纵向堆叠（toast 在上，胶囊在下），不会互相遮挡。
        // 顶部提示避开首行标题和源设置；底栏固定在另一侧。
        h('div', {
          style: {
            position: 'sticky', top: 60, zIndex: 40, height: 0, pointerEvents: 'none',
            display: 'flex', flexDirection: 'column', gap: 6, justifyContent: 'flex-start', alignItems: 'center',
          },
        },
          toast ? h('div', {
            className: 'bt-p-toast',
            style: {
              // 非交互：不拦截其下方 2 秒内的点击（文案由常驻 live region 播报）。
              pointerEvents: 'none', display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
              maxWidth: 'min(92%, 560px)', padding: '7px 14px', borderRadius: 999, fontSize: 12,
              lineHeight: '18px', textAlign: 'center', fontWeight: 500, overflowWrap: 'anywhere',
              background: C.surface, boxShadow: '0 6px 20px rgba(15, 23, 42, 0.16)',
              // 成功 Toast 同样使用可读的 *Text token（DSH 浅色主题的 success-primary 是 green-500，
              // 直接当小字对比度不足）；边框与文字同源，明暗主题下都保持 ≥4.5:1。
              border: '1px solid ' + (toastTone === 'error' ? C.err : (toastTone === 'warn' ? C.warn : C.okText)),
              color: toastTone === 'error' ? C.errText : (toastTone === 'warn' ? C.warnText : C.okText),
            },
          }, toast) : null,
          streamFreeze && h('button', {
            type: 'button',
            className: 'bt-p-btn bt-p-stream-pill',
            onClick: () => applyStreamUpdate(),
            'aria-describedby': LIVE_REGION_ID,
            title: '应用最新搜索结果并回到顶部',
            style: {
              pointerEvents: 'auto', display: 'inline-flex', alignItems: 'center', justifyContent: 'center', gap: 6,
              padding: '7px 15px', borderRadius: 999, fontSize: 12, fontWeight: 600, lineHeight: '18px',
              whiteSpace: 'nowrap', cursor: 'pointer',
            },
          }, pendingNewCount > 0 ? ('↑ 有 ' + pendingNewCount + ' 条新结果 · 更新') : '↑ 结果有更新 · 更新')
        ),

        // 顶栏
        h('div', { className: 'bt-p-heading' },
          h('h2', { style: { margin: 0, fontSize: 17, color: C.text } }, 'BT资源搜索'),
          h('div', { className: 'bt-p-head-actions' },
            h('button', {
              ref: settingsButtonRef,
              type: 'button',
              className: 'bt-p-headbtn',
              onClick: () => {
                commitAccent();
                commitFrost();
                if (!settingsOpen || appearanceOpen) resetSourceDraft(network);
                setSettingsOpen(appearanceOpen || !settingsOpen);
                setAppearanceOpen(false);
                setResetAppearance(false);
              },
              title: '配置聚合数据源、磁力猫镜像与连通测试',
              'aria-expanded': settingsOpen && !appearanceOpen ? 'true' : 'false',
              style: { padding: '5px 11px', fontSize: 12, cursor: 'pointer' },
            }, '⚙️ 源设置'),
            h('button', {
              id: 'bt-appearance-trigger', type: 'button', ref: appearanceButtonRef,
              className: 'bt-p-headbtn bt-p-look-trigger',
              'aria-expanded': appearanceOpen, 'aria-controls': appearanceOpen ? 'bt-appearance-panel' : undefined,
              title: '玻璃底栏、磨砂强度和主题强调色',
              onClick: appearanceOpen ? closeAppearance : openAppearance,
            }, '外观与自定义'),
            h('button', {
              type: 'button',
              className: 'bt-p-headbtn',
              onClick: goHome,
              title: '清空关键词与筛选，回到主页',
              style: { padding: '5px 11px', fontSize: 12, cursor: 'pointer' },
            }, '← 主页')
          )
        ),

        h('span', { ref: gridMeasureRef, 'aria-hidden': 'true', className: 'bt-p-grid-measure' }),
        network.issue && !settingsOpen && !appearanceOpen && h('div', {
          role:'alert', className:'bt-p-source-alert',
          style:{ display:'flex', flexWrap:'wrap', alignItems:'center', gap:8, fontSize:12, color:C.errText,
            padding:'9px 12px', lineHeight:1.5, marginBottom:10, borderRadius:10, background:C.layer2 },
        },
          h('span', { style:{ flex:'1 1 165px' } }, network.issue + '。搜索和测速已暂停。'),
          h('button', { type:'button', className:'bt-p-btn', onClick:() => { resetSourceDraft(network); setSettingsOpen(true); },
            style:{ minHeight:36, padding:'5px 10px', borderRadius:8, color:C.text, background:C.layer, border:'1px solid '+C.border } }, '检查来源设置')
        ),
        appearanceOpen ? appearancePanel : settingsPanel,

        // 仅引擎管理光学装饰层，三个原生按钮始终由 React 持有。
        h('div', { className: 'bt-p-dock-slot' },
          hiddenBars && h('button', {
            type: 'button', className: 'bt-p-restore-bars', onClick: restoreBars,
            // 宿主为底栏预留了 scroll-padding。聚焦已在视野内的吸底按钮时，浏览器仍可能把它滚到屏幕中央。
            onFocus: () => {
              const root = containerRef.current;
              if (root && root.scrollTop !== readingTopRef.current) root.scrollTop = readingTopRef.current;
            },
          }, '显示上下栏'),
          h('div', {
            role: 'tablist',
            'aria-label': 'BT资源搜索视图',
            className: 'bt-p-tabbar shaft-dock',
            ref: dockRef,
            'data-bt-glass': glassEnabled ? 'on' : 'off',
            style: {
              '--bt-frost-radius': (glassEnabled && frostEnabled ? frostRadius(frostRef.current.strength) : 0) + 'px',
              '--bt-lens-radius': (glassEnabled && frostEnabled ? frostRef.current.strength * 4 / 100 : 0) + 'px',
              '--sg-fg': C.text,
              '--sg-surface': C.layer,
              '--sg-subtle': 'color-mix(in srgb, ' + C.muted + ' 65%, ' + C.text + ')',
              '--sg-accent': 'color-mix(in srgb, ' + C.brand + ' 60%, ' + C.text + ')',
            },
          },
            [
              ['search', '搜索'],
              ['history', '历史' + (history.length ? ' (' + history.length + ')' : '')],
              ['favorites', '收藏' + (favorites.length ? ' (' + favorites.length + ')' : '')],
            ].map(([k, label]) =>
              h('button', {
                key: k,
                type: 'button',
                role: 'tab',
                id: 'bt-tab-' + k,
                ref: (el) => { tabRefs.current[k] = el; },
                'aria-selected': tab === k ? 'true' : 'false',
                // 非激活 Tab 的面板不渲染（隐藏而非保留），因此只在面板存在时输出 aria-controls，
                // 避免指向不存在的 id；roving tabindex 让 Tab 键只在当前选中项停留。
                'aria-controls': tab === k ? 'bt-tabpanel-' + k : undefined,
                tabIndex: tab === k ? 0 : -1,
                onClick: () => { switchTab(k); setConfirmClearFav(false); },
                onKeyDown: (e) => onTabKeyDown(e, k),
                className: 'bt-p-tab',
              }, h('span', { className: 'shaft-label' }, label))
            ))
        ),

        // ---------------- 搜索 Tab ----------------
        tab === 'search' && h('div', { className: 'bt-p-tabpanel', role: 'tabpanel', id: 'bt-tabpanel-search', 'aria-labelledby': 'bt-tab-search' },
          // 搜索框（带清空 × 与 取消 按钮）
          h('div', { className: 'bt-p-search-row', style: { display: 'flex', gap: 7, marginBottom: 9 } },
            h('div', { style: { flex: 1, position: 'relative', display: 'flex', alignItems: 'center' } },
              h('input', {
                ref: searchInputRef,
                className: 'bt-p-search-input',
                value: query,
                onChange: (e) => setQuery(e.target.value),
                onKeyDown: (e) => {
                  if (e.key !== 'Enter' || isImeComposing(e)) return;
                  // 阶段39（F2）：连续回车 / 改词重搜做输入防抖——只让 250ms 窗口后的最后一次提交生效；
                  // 新搜索由 runSearch 取消上一批在途请求并去重，旧批次回调因 reqSeq 变化被忽略。
                  clearSubmitTimer();
                  submitTimerRef.current = setTimeout(() => {
                    submitTimerRef.current = null;
                    runSearch();
                  }, SEARCH_SUBMIT_DEBOUNCE_MS);
                },
                placeholder: '输入关键词（多词空格分隔，按 / 快速聚焦）',
                style: {
                  width: '100%', padding: '8px 32px 8px 10px', fontSize: 13.5, boxSizing: 'border-box',
                },
              }),
              query && h('button', {
                onClick: () => { setQuery(''); if (searchInputRef.current) searchInputRef.current.focus(); },
                title: '清空输入',
                'aria-label': '清空输入',
                className: 'bt-p-hit bt-p-search-clear',
                style: {
                  position: 'absolute', right: 3, top: '50%', transform: 'translateY(-50%)',
                  minWidth: 28, minHeight: 28, padding: 0, fontSize: 14, lineHeight: 1,
                },
              }, '×')
            ),
            anyLoading
              ? h('button', {
                  // 阶段39（F2）：双击「搜索」的第二下会落在同一位置刚切换出的「取消」上。
                  // 鼠标双击序列的后续点击 detail>1，属于同一次双击而非主动取消，直接忽略；
                  // 单击「取消」/ 键盘激活（detail 0/1）仍立即取消。
                  onClick: (e) => { if (e && e.detail > 1) return; cancelSearch(); },
                  style: {
                    padding: '8px 16px', borderRadius: 8, border: '1px solid ' + C.err, fontSize: 13.5,
                    background: tint('#dc2626', 0.1), color: C.errText, cursor: 'pointer', fontWeight: 500, whiteSpace: 'nowrap',
                  },
                }, '取消')
              : h('button', {
                  onClick: () => runSearch(),
                  style: {
                    padding: '8px 16px', borderRadius: 8, border: 'none', fontSize: 13.5,
                    background: brandFill, color: C.onBrand, cursor: 'pointer', fontWeight: 500, whiteSpace: 'nowrap',
                  },
                }, '搜索')
          ),

        activeQuery && query.trim() !== activeQuery && h('div', {
          style: { display: 'flex', gap: 8, alignItems: 'center', padding: '0 2px 6px 6px', color: C.muted, fontSize: 12 },
        },
          h('span', { title: activeQuery, style: { flex: 1, overflow: 'hidden', whiteSpace: 'nowrap', textOverflow: 'ellipsis' } },
            '当前搜索 · ', h('bdi', { style: { color: C.text } }, activeQuery)),
          h('button', {
            type: 'button',
            onClick: () => { setQuery(activeQuery); searchInputRef.current?.focus(); },
            style: { minHeight: 40, flexShrink: 0, padding: '4px 10px', borderRadius: 10, cursor: 'pointer', border: '1px solid ' + C.borderStrong, background: C.layer, color: C.brand },
          }, '恢复原词')
        ),

        // 常驻工具条：来源芯片单行横滑（不再换行堆成信息墙）+ 控件行 + 折叠筛选抽屉（阶段69：玻璃工具条 .bt-p-workbar）
        h('div', { className: 'bt-p-workbar' },
            // 来源芯片保留在 DOM，沿用渐隐边缘检测，仅溢出时提示一次横向操作。
            h('div', {
              className: 'bt-p-hscroll',
              role: 'group',
              'aria-label': '数据源',
              'aria-description': SOURCES.length + ' 个选项，左右方向键浏览，Home 和 End 跳到首尾，Enter 或空格选择来源。',
              onKeyDown: onStripKeyDown,
              onFocus: onStripFocus,
              style: {
                display: 'flex', flexWrap: 'nowrap', gap: 5, alignItems: 'center', overflowX: 'auto', overflowY: 'hidden',
                paddingBottom: 2, marginBottom: 6,
              },
            },
              SOURCES.map(([v, label]) => chip(label, source === v, () => {
                if (!canRequest()) return;
                setSource(v);
                if (hasSearched || query.trim()) runSearch(activeQuery || query.trim(), { keepDraft: true, source: v });
              }, { key: 'src-' + v, dotColor: statusDotForSource(v), compact: true }))
            ),
            h('span', { className: 'bt-p-scroll-tip', 'aria-hidden': 'true' }, '左右滑动或用方向键查看更多来源'),
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 5, alignItems: 'center' } },
                (hasSearched || source === 'clm') && h('select', {
                  value: sort,
                  'aria-label': '排序方式',
                  onChange: (e) => {
                    const v = e.target.value;
                    const searched = hasSearched || !!query.trim();
                    setSort(v);
                    saveStr('bt-sort', v);
                    if (source === 'all') {
                      setCurPage(1);
                      if (searched) refreshClmWindowForSort(v);
                    } else if (source === 'clm') {
                      // 单源磁力猫：有效站点排序变化（时间类 ↔ 大小）才重取第 1 页窗口；
                      // 名称 / 做种数没有服务端排序，时间类之间只在页内本地重排。
                      if (searched && clmSiteSortOf(v) !== clmSiteSortOf(sort)) {
                        setCurPage(1);
                        runSearch(activeQuery || query.trim(), { keepDraft: true, sort: v });
                      }
                    } else {
                      setCurPage(1);
                    }
                  },
                  style: { padding: '4px 7px', borderRadius: 7, fontSize: 12, cursor: 'pointer', border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text },
                }, SORT_OPTIONS.map(([v, label]) => h('option', { key: v, value: v }, '排序：' + label))),
                (hasSearched || source === 'clm') && h('button', {
                  type: 'button',
                  'aria-label': '切换排序方向',
                  title: sortOrder === 'asc' ? '当前升序，点击切换为降序' : '当前降序，点击切换为升序',
                  onClick: () => {
                    const next = sortOrder === 'asc' ? 'desc' : 'asc';
                    setSortOrder(next);
                    saveStr('bt-sort-order', next);
                    if (source !== 'clm') setCurPage(1);
                  },
                  style: {
                    padding: '4px 8px', borderRadius: 7, fontSize: 12, cursor: 'pointer',
                    border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, lineHeight: '16px',
                  },
                }, sortOrder === 'asc' ? '↑' : '↓'),
                h('button', {
                  type: 'button',
                  onClick: () => { const next = !filtersOpen; setFiltersOpen(next); saveStr('bt-filters-open', next ? '1' : '0'); },
                  'aria-expanded': filtersOpen ? 'true' : 'false',
                  style: {
                    padding: '4px 9px', borderRadius: 7, fontSize: 12, cursor: 'pointer',
                    border: '1px solid ' + (filtersOpen || activeExtraFiltersCount ? accentTint(0.45) : C.border),
                    background: filtersOpen ? accentTint(0.1) : C.layer, color: filtersOpen ? C.brand : C.text,
                  },
                }, '筛选' + (activeExtraFiltersCount ? ' (' + activeExtraFiltersCount + ')' : '') + (filtersOpen ? ' ▴' : ' ▾')),
                hasSearched && h('button', {
                  type: 'button',
                  onClick: () => { const next = viewMode === 'card' ? 'compact' : 'card'; setViewMode(next); setFavVisibleLimit(FAV_PAGE_SIZE); saveStr('bt-view-mode', next); },
                  title: '切换卡片 / 紧凑列表视图',
                  'aria-pressed': viewMode === 'compact' ? 'true' : 'false',
                  style: { padding: '4px 9px', borderRadius: 7, fontSize: 12, cursor: 'pointer', border: '1px solid ' + C.border, background: C.layer, color: C.text },
                }, viewMode === 'compact' ? '☰ 紧凑' : '▦ 卡片')
            ),

            // 折叠抽屉：类型 / 搜索方式 / 每页条数
            (!hasSearched || filtersOpen) && h('div', { style: { marginTop: 9, paddingTop: 9, borderTop: '1px solid ' + C.border } },
              h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 5, alignItems: 'center', marginBottom: 7 } },
                h('span', { style: { fontSize: 11.5, color: C.muted } }, '类型：'),
                [['all', '全部']].concat(TYPES.map((t) => [t, t])).map(([v, label]) =>
                  chip(label, type === v, () => {
                    setType(v);
                    setCurPage(1);
                    if (source === 'clm' && (hasSearched || query.trim())) runSearch(activeQuery || query.trim(), { keepDraft: true, type: v });
                  }, { key: 'tp-' + v })
                )
              ),
              (filtersOpen) && h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 5, alignItems: 'center', marginBottom: 7 } },
                h('span', { style: { fontSize: 11.5, color: C.muted } }, '体积：'),
                SIZE_RANGES.map(([v, label]) =>
                  chip(label, sizeRange === v, () => { setSizeRange(v); if (source !== 'clm') setCurPage(1); }, { key: 'sr-' + v })
                )
              ),
              (filtersOpen) && h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 5, alignItems: 'center', marginBottom: 7 } },
                h('span', { style: { fontSize: 11.5, color: C.muted } }, '时间：'),
                TIME_RANGES.map(([v, label]) =>
                  chip(label, timeRange === v, () => { setTimeRange(v); if (source !== 'clm') setCurPage(1); }, { key: 'tr-' + v })
                )
              ),
              h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' } },
                h('span', { style: { fontSize: 11.5, color: C.muted } }, '匹配：'),
                chip('广泛', mode === 'broad', () => {
                  setMode('broad');
                  if (hasSearched || query.trim()) runSearch(activeQuery || query.trim(), { keepDraft: true, mode: 'broad' });
                }, { key: 'md-broad', title: '任一词命中即返回' }),
                chip('精准', mode === 'precise', () => {
                  setMode('precise');
                  if (hasSearched || query.trim()) runSearch(activeQuery || query.trim(), { keepDraft: true, mode: 'precise' });
                }, { key: 'md-precise', title: '标题需包含全部关键词' }),
                (hasSearched || source === 'clm') && h('span', { style: { fontSize: 11.5, color: C.muted, marginLeft: 8 } }, '每页：'),
                (hasSearched || source === 'clm') && h('select', {
                  value: String(pageSize),
                  'aria-label': '每页条数',
                  title: '每页显示的条数',
                  onChange: (e) => {
                    const v = parseInt(e.target.value, 10);
                    if (PAGE_SIZES.indexOf(v) < 0) return;
                    setPageSize(v);
                    saveStr('bt-page-size', String(v));
                    setCurPage(1);
                    if (source === 'clm' && (hasSearched || query.trim())) runSearch(activeQuery || query.trim(), { keepDraft: true, pageSize: v });
                  },
                  style: { padding: '4px 7px', borderRadius: 7, fontSize: 12, cursor: 'pointer', border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text },
                }, PAGE_SIZES.map((n) => h('option', { key: n, value: String(n) }, n + ' 条')))
              )
            )
          ),

          // 分源状态摘要：默认只显示一行摘要 + 2px 进度条 + 异常源徽标（失败源仍带独立「重试」）；
          // 成功且正常的源默认折叠，点「来源状态 ▾」才展开全部徽标。
          hasSearched && sourceStatuses.length > 0 && h('div', {
            id: 'bt-p-source-panel',
            ref: (el) => { statusPanelRef.current = el; },
            // 可编程聚焦（tabIndex=-1）：「重试 / 重试全部失败」按钮随状态变 loading 卸载后，
            // 焦点落到来源状态摘要区，而不是 body。
            tabIndex: -1,
            className: 'bt-p-sourcebar',
          },
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center', justifyContent: 'space-between' } },
              h('span', { style: { fontSize: 11.5, color: C.muted, fontWeight: 500 } },
                '已完成 ' + statusDone + '/' + statusTotal + ' 源'
                + (statusOkCount ? ' · 成功 ' + statusOkCount : '')
                + (statusErrorCount ? ' · 失败 ' + statusErrorCount + (statusPartialCount ? '（含部分失败 ' + statusPartialCount + '）' : '') : '')
                + (statusAbortedCount ? ' · 取消 ' + statusAbortedCount : '')
                + (statusRetryCount ? ' · 重试中 ' + statusRetryCount : '')
                + (statusQueuedCount ? ' · 排队 ' + statusQueuedCount : '')
              ),
              h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' } },
                failedSources.length > 0 && h('button', {
                  type: 'button',
                  disabled: anyLoading,
                  onClick: (e) => {
                    const trigger = e && e.currentTarget;
                    retryFailedSources();
                    // 全部失败源转 loading 后按钮卸载：焦点落到来源状态摘要区（再退结果区 / 搜索框）。
                    focusAfterCommit([
                      () => trigger,
                      () => statusPanelRef.current,
                      () => resultsRef.current,
                      () => searchInputRef.current,
                    ]);
                  },
                  title: anyLoading ? '当前搜索结束后可批量重试' : '并发重新拉取全部失败源',
                  style: {
                    padding: '2px 10px', borderRadius: 999, fontSize: 11.5, cursor: anyLoading ? 'default' : 'pointer', fontWeight: 500,
                    minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                    border: '1px solid ' + C.err, background: tint('#dc2626', 0.08), color: C.errText,
                  },
                }, '↻ 重试全部失败 (' + failedSources.length + ')'),
                h('button', {
                  type: 'button',
                  onClick: () => setStatusExpanded((v) => !v),
                  'aria-expanded': statusExpanded ? 'true' : 'false',
                  // 展开列表只有在可见源非空时才存在，收起时不输出悬空的 aria-controls。
                  'aria-controls': visibleStatuses.length > 0 ? 'bt-p-source-status' : undefined,
                  title: statusExpanded ? '收起全部来源状态' : '展开查看全部来源状态',
                  style: {
                    padding: '2px 9px', borderRadius: 999, fontSize: 11.5, cursor: 'pointer', fontWeight: 500,
                    minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                    border: '1px solid ' + (statusExpanded ? accentTint(0.45) : C.border),
                    background: statusExpanded ? accentTint(0.1) : C.layer,
                    color: statusExpanded ? C.brand : C.text,
                  },
                }, '来源状态' + (statusExpanded ? ' ▴' : ' ▾'))
              )
            ),
            anyLoading && statusTotal > 0 && h('div', {
              role: 'progressbar', 'aria-label': '数据源加载进度',
              'aria-valuemin': 0, 'aria-valuemax': statusTotal, 'aria-valuenow': statusDone,
              style: { height: 2, marginTop: 6, borderRadius: 1, background: C.border, overflow: 'hidden' },
            }, h('div', {
              style: { height: '100%', width: Math.round((statusDone / statusTotal) * 100) + '%', background: C.brand, transition: 'width .2s ease' },
            })),
            visibleStatuses.length > 0 && h('div', {
              id: 'bt-p-source-status',
              style: { display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center', marginTop: anyLoading && statusTotal > 0 ? 8 : 6 },
            },
              visibleStatuses.map((s) => {
                const isError = s.status === 'error';
                const isAborted = s.status === 'aborted';
                const isOk = s.status === 'ok';
                const keptCount = isError ? (s.retainedCount ?? s.items.length) : 0;
                const col = isError ? C.errText : (isAborted ? C.warnText : C.muted);
                const badgeText = s.status === 'loading'
                  ? s.label + (s.queued ? ' 排队中' : s.retryFailure ? ' 重试中…' : ' 加载中…')
                  : (isOk
                    ? s.label + ' ✓ ' + s.items.length + (s.ms ? ' (' + (s.ms / 1000).toFixed(1) + 's)' : '')
                    : (isAborted
                      ? s.label + ' 已取消'
                      : (isError
                        // 部分结果 + errors：保留已返回条数并可见地标为失败（不再只把错误藏在 title）。
                        ? s.label + ' ✗ ' + (s.partialCount ? '部分 ' + s.partialCount + ' 条 · ' : '')
                          + (keptCount > 0 ? '保留旧结果 ' + keptCount + ' 条 · ' : '') + (s.error || '失败').slice(0, 28)
                        : s.label)));
                return h('span', {
                  key: 'st-' + s.id,
                  title: s.error || badgeText,
                  style: {
                    display: 'inline-flex', alignItems: 'center', gap: 5,
                    padding: '2px 8px', borderRadius: 999, fontSize: 11.5,
                    // 正常/加载中徽标走中性色，只有失败/取消保留语义色；彩色留给做种徽标等数据。
                    color: col,
                    background: isError ? tint('#dc2626', 0.08) : (isAborted ? tint('#d97706', 0.08) : C.layer),
                    border: '1px solid ' + (isError ? tint('#dc2626', 0.3) : (isAborted ? tint('#d97706', 0.3) : C.border)),
                    fontWeight: isOk || s.status === 'loading' ? 400 : 500,
                  },
                },
                  badgeText,
                  isError && h('button', {
                    type: 'button',
                    disabled: retrySlotsFull,
                    title: retrySlotsFull ? '并发请求已满，请稍后重试' : '重试该来源',
                    onClick: (e) => {
                      const trigger = e && e.currentTarget;
                      retrySource(s.id);
                      // 该源转 loading 后错误徽标连同「重试」按钮一起卸载：焦点落到来源状态摘要区。
                      focusAfterCommit([
                        () => trigger,
                        () => statusPanelRef.current,
                        () => resultsRef.current,
                        () => searchInputRef.current,
                      ]);
                    },
                    style: {
                      marginLeft: 2, padding: '0 6px', borderRadius: 999, fontSize: 11, cursor: retrySlotsFull ? 'default' : 'pointer',
                      minHeight: 24, minWidth: 28, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                      border: '1px solid ' + C.err, background: C.layer, color: C.errText,
                    },
                  }, '重试')
                );
              })
            )
          ),

          poolState.fallbackNote && h('div', { className: 'bt-p-fallbacknote' }, poolState.fallbackNote),

          error && h('div', {
            role: 'alert',
            style: {
              display: 'flex', alignItems: 'flex-start', gap: 8, marginBottom: 8, padding: '8px 11px', borderRadius: 9,
              background: tint('#dc2626', 0.07), border: '1px solid ' + tint('#dc2626', 0.3), color: C.errText,
              fontSize: 12, lineHeight: '18px',
            },
          },
            h('span', { 'aria-hidden': true, style: { flexShrink: 0, fontWeight: 700 } }, '⚠'),
            h('span', { style: { minWidth: 0, overflowWrap: 'anywhere' } }, error)
          ),

          // 结果内二次过滤栏 + 一键复制给 AI 挑版本
          hasSearched && mergedPool.length > 0 && h('div', { className: 'bt-p-filterbar' },
            // 第一行：筛选输入 + 文件类型 + 清空 + 复制给 AI
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' } },
              h('div', { style: { flex: '1 1 180px', position: 'relative', display: 'flex', alignItems: 'center' } },
                h('input', {
                  ref: filterInputRef,
                  value: filterText,
                  'aria-label': '结果内筛选',
                  onChange: (e) => { setFilterText(e.target.value); if (source !== 'clm') setCurPage(1); },
                  placeholder: '结果内筛选（空格 AND，-词排除，如 1080p -720p）',
                  style: {
                    width: '100%', padding: '5px 30px 5px 8px', borderRadius: 7, fontSize: 12,
                    border: '1px solid ' + C.border, background: C.layer, color: C.text, boxSizing: 'border-box',
                  },
                }),
                filterText && h('button', {
                  type: 'button',
                  onClick: (e) => {
                    const trigger = e && e.currentTarget;
                    setFilterText('');
                    if (source !== 'clm') setCurPage(1);
                    // 清空后“×”按钮随 filterText 置空而卸载：若它仍存在且可聚焦则回同一按钮，
                    // 否则回退到对应的“结果内筛选”输入框（再退结果区 / 搜索框）。
                    focusAfterCommit([
                      () => trigger,
                      () => filterInputRef.current,
                      () => resultsRef.current,
                      () => searchInputRef.current,
                    ]);
                  },
                  'aria-label': '清空结果内筛选',
                  title: '清空结果内筛选',
                  className: 'bt-p-hit',
                  style: { position: 'absolute', right: 1, minWidth: 28, minHeight: 28, background: 'none', border: 'none', cursor: 'pointer', color: C.muted, fontSize: 13, padding: 0 },
                }, '×')
              ),
              h('select', {
                value: fileType,
                'aria-label': '文件类型筛选',
                title: '按文件类型本地筛选（零网络请求）',
                onChange: (e) => { setFileType(e.target.value); if (source !== 'clm') setCurPage(1); },
                style: {
                  padding: '4px 7px', borderRadius: 7, fontSize: 11.5, cursor: 'pointer',
                  border: '1px solid ' + (fileType !== 'all' ? accentTint(0.45) : C.border),
                  background: fileType !== 'all' ? accentTint(0.1) : C.layer,
                  color: fileType !== 'all' ? C.brand : C.text,
                },
              }, FILE_TYPE_OPTIONS.map(([v, label]) => h('option', { key: v, value: v }, label))),
              h('button', {
                type: 'button',
                onClick: (e) => clearSecondaryFilters({ trigger: e && e.currentTarget }),
                disabled: !hasSecondaryFilters,
                'aria-label': '一键清空二次筛选',
                title: '一键清空结果内筛选词与全部快捷标签',
                style: {
                  padding: '4px 10px', borderRadius: 999, fontSize: 11.5, whiteSpace: 'nowrap',
                  minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                  cursor: hasSecondaryFilters ? 'pointer' : 'default',
                  opacity: hasSecondaryFilters ? 1 : 0.45,
                  border: '1px solid ' + (hasSecondaryFilters ? C.err : C.border),
                  background: hasSecondaryFilters ? tint('#dc2626', 0.1) : C.layer,
                  color: hasSecondaryFilters ? C.errText : C.muted,
                  fontWeight: hasSecondaryFilters ? 500 : 400,
                },
              }, hasSecondaryFilters ? ('清空筛选 (' + secondaryFilterCount + ')') : '清空筛选'),
              h('button', {
                type: 'button',
                onClick: () => {
                  const prompt = formatForAiPrompt(activeQuery || query, filteredAndSorted);
                  handleCopy(prompt, 'ai-copy', '已复制前 ' + Math.min(20, filteredAndSorted.length) + ' 条给 AI，直接粘贴到对话即可');
                },
                disabled: filteredAndSorted.length === 0,
                title: '把当前筛选后的前 20 条整理成精简提示词复制到剪贴板，发给 DSH AI 对比画质与字幕组',
                style: {
                  padding: '4px 10px', borderRadius: 999, fontSize: 11.5, cursor: filteredAndSorted.length ? 'pointer' : 'default',
                  minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                  // 复制成功态用品牌色而非绿色，避免与「来源成功/已取用」状态混淆，同时保持高对比。
                  border: '1px solid ' + (copiedKey === 'ai-copy' ? C.brand : accentTint(0.45)),
                  background: copiedKey === 'ai-copy' ? accentTint(0.14) : accentTint(0.1),
                  color: C.brand, fontWeight: 500, whiteSpace: 'nowrap',
                },
              }, copiedKey === 'ai-copy' ? '✓ 已复制给 AI' : '✨ 复制给 AI 挑版本'),
              // 次要操作：导出当前筛选 + 排序后的全部结果（非当前页），复用 downloadTextFile。
              h('button', {
                type: 'button',
                onClick: () => {
                  const items = filteredAndSorted;
                  if (!items.length) { showToast('当前没有可导出的结果', 'error'); return; }
                  const now = new Date();
                  const filename = 'bt-results-' + exportFileStamp(now) + '.txt';
                  const content = formatResultsForExport(items, {
                    exportedAt: now,
                    query: activeQuery || query.trim(),
                    source, sort, sortOrder, appendTrackers,
                    includesClm: source === 'all' && enabledSources.includes('clm'),
                    // 流式加载中（仍有来源在接收）如实标注非最终完整结果；导出内容仍是当前筛选快照。
                    loading: anyLoading,
                  });
                  if (downloadTextFile(filename, content)) showToast('已导出 ' + items.length + ' 条结果：' + filename);
                  else showToast('导出失败', 'error');
                },
                disabled: filteredAndSorted.length === 0,
                'aria-label': '导出当前筛选结果为 txt 文件',
                title: filteredAndSorted.length
                  ? '把当前筛选与排序后的全部结果导出为 .txt（每条含标题、来源、类型、大小、日期、做种/下载数与完整磁力链接，不受当前页限制）'
                  : '当前没有可导出的结果',
                style: {
                  padding: '4px 10px', borderRadius: 999, fontSize: 11.5, whiteSpace: 'nowrap',
                  minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                  cursor: filteredAndSorted.length ? 'pointer' : 'default',
                  opacity: filteredAndSorted.length ? 1 : 0.45,
                  border: '1px solid ' + C.borderStrong,
                  background: C.layer, color: C.text, fontWeight: 400,
                },
              }, '导出结果 .txt')
            ),
            // 常用筛选入口固定在横滑区外，防止窄屏下跟随标签一起被移出视口。
            h('div', {className:'bt-p-preset-grid'},
            h(SavedFilterPicker, {
              key:activeQuery + ':' + source,
              current:{filterText, quickFilters, sizeRange, timeRange, fileType},
              remotePage:source === 'clm',
              notify:showToast,
              apply: item => {
                streamFreezeRef.current = null;
                setFilterText(item.filterText);
                setQuickFilters(item.quickFilters);
                setSizeRange(item.sizeRange);
                setTimeRange(item.timeRange);
                setFileType(item.fileType);
                if (source !== 'clm') setCurPage(1);
              },
            }),
            // 第二行：快捷筛选标签单行横滑（9 个 chip 全部保留在 DOM）。
            h('div', {
              className: 'bt-p-hscroll',
              role: 'group',
              'aria-label': '快捷筛选',
              'aria-description': QUICK_FILTERS.length + ' 个选项，可多选。左右方向键浏览，Home 和 End 跳到首尾，Enter 或空格切换筛选。',
              onKeyDown: onStripKeyDown,
              onFocus: onStripFocus,
              style: {
                display: 'flex', flexWrap: 'nowrap', gap: 5, alignItems: 'center', overflowX: 'auto', overflowY: 'hidden',
                paddingBottom: 2,
              },
            },
              QUICK_FILTERS.map((qf) => {
                const active = quickFilters.indexOf(qf.id) >= 0;
                return chip(qf.label, active, () => {
                  setQuickFilters((prev) => prev.indexOf(qf.id) >= 0 ? prev.filter((x) => x !== qf.id) : prev.concat([qf.id]));
                  if (source !== 'clm') setCurPage(1);
                }, { key: 'qf-' + qf.id });
              })
            )
            )
          ),

          !anyLoading && !error && !hasSearched && homePanel,

          // 首屏加载态：3 张静态轻骨架卡（不带动画、不参与结果计数）+ 进度摘要替代单行灰字。
          anyLoading && mergedPool.length === 0 && h('div', { 'aria-busy': 'true', style: { padding: '4px 0 2px' } },
            h('div', { style: { display: 'flex', alignItems: 'center', justifyContent: 'center', flexWrap: 'wrap', gap: 8, padding: '6px 0 12px', color: C.muted, fontSize: 12.5 } },
              h('span', { style: { width: 6, height: 6, borderRadius: 3, background: C.brand, display: 'inline-block', opacity: 0.7 } }),
              h('span', {}, '正在并发检索数据源…（可随时切换来源或点「取消」）'),
              h('span', { style: { color: C.muted } }, '已完成 ' + statusDone + '/' + statusTotal + ' 源')
            ),
            [0, 1, 2].map((i) => h('div', {
              key: 'bt-skeleton-' + i,
              'aria-hidden': true,
              className: 'bt-p-skeleton',
              style: { padding: '13px 13px 14px', marginBottom: 9, borderRadius: 11 },
            },
              h('div', { className: 'bt-p-sk-bar', style: { height: 12, width: ['72%', '56%', '64%'][i], borderRadius: 4, marginBottom: 11 } }),
              h('div', { style: { display: 'flex', gap: 6, alignItems: 'center' } },
                h('div', { className: 'bt-p-sk-bar', style: { height: 10, width: 38, borderRadius: 999 } }),
                h('div', { className: 'bt-p-sk-bar', style: { height: 10, width: ['46%', '34%', '52%'][i], borderRadius: 4 } })
              )
            ))
          ),

          !anyLoading && !error && hasSearched && pageItems.length === 0 && h('div', {
            className: 'bt-p-empty',
            'data-tone': allSourcesFailed ? 'error' : undefined,
          },
            h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, allSourcesFailed ? '⚠' : ((allSourcesAborted || cancelledEmpty) ? '↻' : '⌕')),
            allSourcesFailed
              ? h('div', { className: 'bt-p-empty-body' },
                  h('div', { className: 'bt-p-empty-title' }, '全部数据源均请求失败'),
                  h('div', { className: 'bt-p-empty-desc' },
                    sourceStatuses.slice(0, 3).map((s) => s.label + '：' + (s.error || '失败')).join('；')
                    + (sourceStatuses.length > 3 ? ' 等 ' + sourceStatuses.length + ' 个源' : '')
                  ),
                  h('button', {
                    onClick: (e) => {
                      const trigger = e && e.currentTarget;
                      retryFailedSources();
                      // 空态整块随 loading 卸载：焦点先交给来源状态摘要区（存在）→ 结果区 → 搜索框。
                      focusAfterCommit([
                        () => trigger,
                        () => statusPanelRef.current,
                        () => resultsRef.current,
                        () => searchInputRef.current,
                      ]);
                    },
                    style: {
                      padding: '6px 16px', borderRadius: 8, border: 'none',
                      background: brandFill, color: C.onBrand, fontSize: 12.5, fontWeight: 500, cursor: 'pointer',
                    },
                  }, '重试全部')
                )
              : (allSourcesAborted || cancelledEmpty)
                ? h('div', { className: 'bt-p-empty-body' },
                    h('div', { className: 'bt-p-empty-title' }, '已取消搜索'),
                    h('div', { className: 'bt-p-empty-desc' }, '当前搜索已被手动取消，可随时重新发起。'),
                    h('button', {
                      onClick: () => runSearch(activeQuery || query, { keepDraft: true }),
                      style: {
                        padding: '6px 16px', borderRadius: 8, border: 'none',
                        background: brandFill, color: C.onBrand, fontSize: 12.5, fontWeight: 500, cursor: 'pointer',
                      },
                    }, '重新搜索')
                  )
              : (mergedPool.length > 0
                ? h('div', { className: 'bt-p-empty-body' },
                    h('div', { className: 'bt-p-empty-title' }, '没有匹配条目'),
                    h('div', { className: 'bt-p-empty-desc' }, '筛选前有 ' + mergedPool.length + ' 条，点击标签移除单个条件。'),
                    emptyFilterChoices(),
                    h('button', {
                      onClick: (e) => clearSecondaryFilters({ trigger: e && e.currentTarget }),
                      style: {
                        marginTop: 10, padding: '5px 14px', borderRadius: 8, border: 'none',
                        background: brandFill, color: C.onBrand, fontSize: 12, fontWeight: 500, cursor: 'pointer',
                      },
                    }, '清空二次筛选')
                  )
                : h('div', { className: 'bt-p-empty-body' },
                    h('div', { className: 'bt-p-empty-title' }, '未找到结果'),
                    h('div', { className: 'bt-p-empty-desc' },
                      '没有找到「' + (activeQuery || query) + '」相关的资源。可尝试英文原名（适合 Nyaa / 海盗湾）、切换来源或改为「广泛」匹配。',
                      eztvInScope && h('div', {
                        style: { fontSize: 12, lineHeight: 1.6, marginTop: 8, color: C.muted },
                      }, '提示：EZTV 只收录最新 100 条，旧剧集可能不在列表中；可切换其他来源或稍后重试。')
                    )
                  )
              )
          ),

          // 结果区容器：tabIndex=-1 供程序聚焦（应用流式更新后接住焦点），并作为可命名 region 供读屏定位。
          pageItems.length > 0 && h('div', { ref: resultsRef, tabIndex: -1, role: 'region', 'aria-label': '搜索结果' },
            // 统计行 + 本页全选
            h('div', {
              className: 'bt-p-stats',
            },
              h('span', {}, statsText),
              h('div', { style: { display: 'flex', gap: 6 } },
                h('button', {
                  type: 'button',
                  onClick: toggleSelectPage, disabled: !pageKeys.length,
                  style: {
                    padding: '2px 8px', borderRadius: 6, fontSize: 11.5, cursor: 'pointer',
                    minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                    border: '1px solid ' + C.border, background: C.layer, color: C.text,
                  },
                }, allPageSelected ? '取消全选本页' : '全选本页'),
                h('button', {
                  type: 'button',
                  onClick: invertSelectPage, disabled: !pageKeys.length,
                  style: {
                    padding: '2px 8px', borderRadius: 6, fontSize: 11.5, cursor: 'pointer',
                    minHeight: 24, display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                    border: '1px solid ' + C.border, background: C.layer, color: C.text,
                  },
                }, '反选本页')
              )
            ),
            renderItems('search', pageItems.map((r, i) => renderItem(r, pageItemKeys[i], {
              selectable: true,
              compact: viewMode === 'compact',
              grid: pageLayouts.search.mode === 'grid',
              hlTokens: searchHighlightTokens,
            }))),
            renderPager()
          ),

        // 吸底批量操作栏（勾选 1 条以上出现；阶段70：玻璃操作带 .bt-p-bulkbar）
        selectedItems.length > 0 && h('div', { className: 'bt-p-bulkbar' },
            h('span', { style: { fontSize: 12.5, fontWeight: 600, color: C.text } },
              '已选 ' + selectedItems.length + ' 项'
              + (selectedTotalBytes.sum > 0
                ? '（共 ' + (selectedTotalBytes.hasUnknown ? '≥ ' : '') + fmtSize(selectedTotalBytes.sum) + '）'
                : '')
            ),
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6 } },
              h('button', {
                onClick: () => {
                  const mags = selectedItems.map((r) => enrichMagnet(magnetForItem(r), appendTrackers)).filter(Boolean);
                  if (!mags.length) { showToast('选中条目没有磁力链接'); return; }
                  handleCopy(mags.join('\n'), 'batch-copy', '已复制 ' + mags.length + ' 条磁力链接（换行分隔）', () => markGrabbed(selectedItems.filter(r => magnetForItem(r))));
                },
                style: { padding: '5px 12px', borderRadius: 7, border: 'none', background: brandFill, color: C.onBrand, fontSize: 12, fontWeight: 500, cursor: 'pointer' },
              }, copiedKey === 'batch-copy' ? '✓ 已复制全部' : '复制全部磁力'),
              h('button', {
                onClick: () => addFavoritesBatch(selectedItems),
                'aria-disabled': favoritesBlocked || undefined,
                title: favoritesBlocked ? '收藏只读，请到收藏页重新读取' : undefined,
                style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer' },
              }, '批量收藏'),
              h('button', {
                onClick: () => { selectedRecordsRef.current.clear(); setSelectedKeys(new Set()); },
                style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.muted, fontSize: 12, cursor: 'pointer' },
              }, '清空')
            )
          )
        ),

        // ---------------- 历史 Tab ----------------
        tab === 'history' && h('div', { className: 'bt-p-tabpanel', role: 'tabpanel', id: 'bt-tabpanel-history', 'aria-labelledby': 'bt-tab-history' },
          h('div', { style: { display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 8 } },
            h('h3', { style: { margin: 0, fontSize: 14.5, color: C.text } }, '搜索历史'),
            history.length > 0 && !clearPrompt && h('button', {
              type: 'button', ref: historyClearRef, onClick: askClearHistory,
              style: { padding: '6px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.errText, cursor: 'pointer', fontSize: 12 },
            }, '清空历史')
          ),
          historyState.issue && h('div', { role: 'alert', className: 'bt-p-tagpanel' },
            h('p', { style: { margin: '0 0 8px', color: C.errText } }, historyState.issue),
            h('button', { type: 'button', ref: historyReloadRef, onClick: cancelClearHistory }, '重新读取历史')
          ),
          clearPrompt && h('div', {
            role: 'group', 'aria-label': '确认清空搜索历史', className: 'bt-p-tagpanel bt-p-history-confirm',
            style: { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8 },
          },
            h('span', { id: 'bt-clear-history-description', style: { flex: '1 0 100%', color: C.text, fontSize: 13, lineHeight: 1.5 } },
              '清空全部 ' + clearPrompt.snapshot.items.length + ' 条搜索历史？收藏标签将保留。'),
            clearPrompt.kind && h('span', { role: 'status', style: { flexBasis: '100%', color: C.muted } }, '等待写入，可取消'),
            h('button', {
              type: 'button', ref: historyCancelRef, onClick: cancelClearHistory, 'aria-describedby': 'bt-clear-history-description',
              style: { padding: '7px 14px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, cursor: 'pointer' },
            }, '取消'),
            h('button', {
              type: 'button', onClick: clearHistory, 'aria-disabled': !!clearPrompt.kind, 'aria-describedby': 'bt-clear-history-description',
              style: { padding: '7px 14px', borderRadius: 7, border: '1px solid ' + C.errText, background: C.layer, color: C.errText, cursor: 'pointer' },
            }, '确认清空')
          ),
          // 阶段57：历史页收藏标签区升级为 .bt-p-tagpanel 静态玻璃面板（内边距/间距/标签行为不变）。
          h('div', { className: 'bt-p-tagpanel' },
            h('div', { style: { display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap', marginBottom: favoriteTags.length ? 8 : 4 } },
              h('span', { style: { fontSize: 12.5, color: C.muted, fontWeight: 500 } }, '★ 收藏标签' + (favoriteTags.length ? ' (' + favoriteTags.length + ')' : '')),
              favoriteTags.length > 0 && h('span', { style: { fontSize: 11.5, color: C.muted } }, '点标签即搜 · 清空历史仍保留')
            ),
            favoriteTags.length === 0
              ? h('div', { className: 'bt-p-empty bt-p-empty-mini' },
                  h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, '★'),
                  h('span', { className: 'bt-p-empty-desc' }, '还没有收藏标签，点击下方历史条目右侧的 ☆ 即可收藏到标签。'))
              : h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6 } },
                  favoriteTags.map((tg) => h('span', {
                    key: 'ftag-' + tg,
                    // 阶段57：历史页收藏标签胶囊与首页统一为 .bt-p-favpill 玻璃药丸，文案/移除按钮/热区不变。
                    className: 'bt-p-favpill',
                  },
                    h('button', {
                      type: 'button',
                      title: '按收藏标签搜索：' + tg,
                      onClick: (e) => {
                        const trigger = e && e.currentTarget;
                        switchTab('search');
                        runSearch(tg);
                        // 历史面板随即卸载：焦点交给搜索框（或结果区），不落 body。
                        focusAfterCommit([() => trigger, () => searchInputRef.current, () => resultsRef.current]);
                      },
                      style: { border: 'none', background: 'transparent', color: C.text, cursor: 'pointer', fontSize: 12.5, padding: 0 },
                    }, '★ ' + tg),
                    h('button', {
                      type: 'button',
                      title: '移除收藏标签',
                      'aria-label': '移除收藏标签：' + tg,
                      ref: (el) => { if (el) favTagRemoveRefs.current.set(tg, el); else favTagRemoveRefs.current.delete(tg); },
                      onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); removeFavoriteTag(tg, { trigger: e && e.currentTarget }); },
                      className: 'bt-p-hit',
                      style: { border: 'none', background: 'transparent', color: C.muted, cursor: 'pointer', fontSize: 13, padding: 0 },
                    }, '×')
                  ))
                )
          ),
          !historyState.issue && history.length === 0 && h('div', { className: 'bt-p-empty' },
            h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, '↻'),
            h('div', { className: 'bt-p-empty-title' }, '暂无搜索历史'),
            h('div', { className: 'bt-p-empty-desc' }, '搜索过的关键词会保存在这里，点击历史关键词即可再次搜索。')
          ),
          history.map((kw) => {
            const fav = hasFavoriteTag(kw);
            return h('div', {
              key: kw,
              style: {
                display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8,
                padding: '4px 8px 4px 11px', marginBottom: 5, border: '1px solid ' + C.border, borderRadius: 8, background: C.layer2,
              },
            },
              h('button', {
                type: 'button',
                onClick: (e) => {
                  const trigger = e && e.currentTarget;
                  switchTab('search');
                  runSearch(kw);
                  // 切到搜索页后原历史行卸载：焦点落到搜索框（再退结果区），不落 body。
                  focusAfterCommit([() => trigger, () => searchInputRef.current, () => resultsRef.current]);
                },
                title: '按该关键词重新搜索',
                style: {
                  flex: 1, minWidth: 0, textAlign: 'left', cursor: 'pointer', fontSize: 13, color: C.text,
                  background: 'none', border: 'none', padding: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                },
              }, kw),
              h('button', {
                type: 'button',
                title: fav ? '移出收藏标签' : '收藏到标签',
                'aria-label': (fav ? '移出收藏标签：' : '收藏到标签：') + kw,
                'aria-pressed': fav ? 'true' : 'false',
                onClick: (e) => { if (e && e.stopPropagation) e.stopPropagation(); toggleFavoriteTag(kw); },
                className: 'bt-p-hit',
                style: { background: 'none', border: 'none', cursor: 'pointer', color: fav ? C.starGlyph : C.muted, fontSize: 15, padding: 0 },
              }, fav ? '★' : '☆'),
              h('button', {
                type: 'button',
                ref: (el) => { if (el) historyDeleteRefs.current.set(kw, el); else historyDeleteRefs.current.delete(kw); },
                onClick: (e) => removeHistoryItem(kw, e?.currentTarget),
                title: '删除这条历史',
                'aria-label': '删除这条历史',
                className: 'bt-p-hit',
                style: { background: 'none', border: 'none', cursor: 'pointer', color: C.muted, fontSize: 14, padding: 0 },
              }, '×')
            )
          })
        ),

        // ---------------- 收藏 Tab ----------------
        tab === 'favorites' && h('div', {
          ref: (el) => { favoritesPanelRef.current = el; },
          className: 'bt-p-tabpanel',
          role: 'tabpanel', id: 'bt-tabpanel-favorites', 'aria-labelledby': 'bt-tab-favorites',
          // 可编程聚焦（tabIndex=-1，不进 Tab 顺序）：最后一批「显示更多」按钮卸载后焦点落到这里，
          // 而不是掉到 body；随后按 Tab 会从 Tab 顺序中面板之后的下一个可聚焦元素继续。
          tabIndex: -1,
        },
          favoritesBlocked && h('div', {
            className: 'bt-p-fav-protection',
            style: { color: C.text, background: C.surface, border: '1px solid ' + C.err, borderRadius: 10,
              padding: '10px 12px', marginBottom: 10, fontSize: 12.5, lineHeight: 1.55, overflowWrap: 'anywhere' },
          },
            h('div', { role: 'alert' },
              h('strong', { style: { color: C.errText } }, '收藏只读'),
              h('div', {}, favoritesState.issue === 'records'
                ? '发现 ' + favoritesState.skipped + ' 条异常记录，' + favorites.length + ' 条可用。'
                : favoritesState.issue === 'unreadable'
                  ? '无法读取本地收藏，暂时无法统计条数或备份。'
                  : '收藏数据格式异常，暂时无法统计条数。'),
              h('div', {}, '已保留原数据并禁用写入。' + (favoritesState.issue === 'unreadable'
                ? '请检查存储权限后重新读取。' : '请先备份原始内容，修复后重新读取。'))
            ),
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 8, marginTop: 8 } },
              typeof favoritesState.raw === 'string' && h('button', {
                type: 'button', className: 'bt-p-btn',
                onClick: () => {
                  if (downloadTextFile('bt-favorites-original.txt', favoritesState.raw)) showToast('已发起原始内容下载');
                  else showToast('原始内容备份失败，未修改本地收藏', 'error');
                },
                style: { minHeight: 34, padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, cursor: 'pointer' },
              }, '备份原始内容'),
              h('button', {
                type: 'button', className: 'bt-p-btn', ref: favReloadRef, onClick: rereadFavorites,
                style: { minHeight: 34, padding: '5px 10px', borderRadius: 7, border: 'none', background: brandFill, color: C.onBrand, cursor: 'pointer' },
              }, '重新读取')
            )
          ),
          fileView && h('div', {
            className: 'bt-p-file-progress bt-p-tagpanel', role: 'group',
            'aria-label': fileView.kind === 'import' ? '导入进度' : '备份进度',
            style: { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8, lineHeight: 1.5 },
          },
            h('div', { role: fileView.retry ? 'alert' : 'status', id: 'bt-file-status',
              style: { flexBasis: '100%', fontSize: 13, color: fileView.retry ? C.errText : C.text } }, fileView.message),
            fileView.retry && h('button', {
              type: 'button', ref: fileActionRef, onClick: () => retryTransfer(fileView.id), 'aria-describedby': 'bt-file-status',
              style: { minHeight: 36, padding: '6px 12px', borderRadius: 7, border: 'none', background: brandFill, color: C.onBrand, cursor: 'pointer' },
            }, fileView.kind === 'import' ? '重试导入' : '重试备份'),
            h('button', {
              type: 'button', ref: fileView.retry ? null : fileActionRef, onClick: () => cancelTransfer(fileView.id), 'aria-describedby': 'bt-file-status',
              style: { minHeight: 36, padding: '6px 12px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, cursor: 'pointer' },
            }, fileView.kind === 'import' ? '取消导入' : '取消备份')
          ),
          importPreview && h('div', {
            className: 'bt-p-import-preview bt-p-tagpanel', role: 'group', 'aria-label': '导入预览',
            style: { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8, lineHeight: 1.6 },
          },
            h('strong', { style: { flexBasis: '100%', color: C.text } }, '导入预览'),
            h('div', { id: 'bt-import-summary', style: { flexBasis: '100%', fontSize: 13, color: C.text } }, importPreview.summary),
            h('button', {
              type: 'button', ref: importCancelRef, onClick: cancelImportPreview, 'aria-describedby': 'bt-import-summary',
              style: { minHeight: 36, padding: '6px 12px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, cursor: 'pointer' },
            }, '取消'),
            h('button', {
              type: 'button', onClick: () => confirmImport(importPreview), 'aria-describedby': 'bt-import-summary',
              style: { minHeight: 36, padding: '6px 12px', borderRadius: 7, border: 'none', background: brandFill, color: C.onBrand, cursor: 'pointer' },
            }, '确认导入')
          ),
          // 阶段57：收藏页筛选/操作工具条升级为 .bt-p-favbar 静态玻璃面板（内部输入框/按钮保持原实底控制样式）。
          h('div', { className: 'bt-p-favbar' },
            h('input', {
              value: favFilter,
              // 搜索词一变就回到初始批次（同步重置，避免先按旧上限渲染一大批再收缩）。
              onChange: (e) => { setFavFilter(e.target.value); setFavVisibleLimit(FAV_PAGE_SIZE); },
              placeholder: '在收藏中搜索…',
              style: { flex: '1 1 160px', padding: '6px 9px', borderRadius: 8, fontSize: 12.5, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text },
            }),
            h('div', { style: { display: 'flex', flexWrap: 'wrap', gap: 6 } },
              favorites.length > 0 && h('button', {
                onClick: () => {
                  const mags = sortedFavorites.map((r) => enrichMagnet(magnetForItem(r), appendTrackers)).filter(Boolean);
                  if (!mags.length) { showToast('当前列表没有磁力链接'); return; }
                  handleCopy(mags.join('\n'), 'fav-copy-all', '已复制 ' + mags.length + ' 条收藏磁力');
                },
                style: { padding: '5px 10px', borderRadius: 7, border: 'none', background: brandFill, color: C.onBrand, fontSize: 12, cursor: 'pointer' },
              }, copiedKey === 'fav-copy-all' ? '✓ 已复制' : '批量复制磁力'),
              favorites.length > 0 && h('button', {
                onClick: () => {
                  const lines = sortedFavorites.map(r => '# ' + (r.title || '') + '\n' + (resourceIdentity(r).conflict
                    ? '（资源标识冲突）' : enrichMagnet(magnetForItem(r), appendTrackers) || '')).join('\n');
                  if (downloadTextFile('bt-favorites.txt', lines)) showToast('已导出 bt-favorites.txt');
                  else showToast('导出失败', 'error');
                },
                style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer' },
              }, '导出 .txt'),
              !favoritesBlocked && favorites.length > 0 && h('button', {
                type: 'button', ref: backupButtonRef, disabled: !!fileView && !fileView.retry,
                onClick: () => {
                  if (!favoritesReadable()) return;
                  startTransfer({ kind: 'export', snapshot: favoritesRef.current, exportedAt: new Date().toISOString() });
                },
                style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer' },
              }, '备份 JSON'),
              h('button', {
                type: 'button', ref: importButtonRef, disabled: favoritesBlocked || (!!fileView && !fileView.retry),
                onClick: () => {
                  if (pendingFavoriteRef.current) return warnPendingFavorite();
                  if (favoritesBlocked || !favoritesReadable()) return;
                  // 文件选择器打开期间其他窗口也可能移除收藏。此时的旧条目不能当作新导入复活。
                  dropImportPreview();
                  endFavoriteFile();
                  favPickerRef.current = { epoch: ++favReadEpoch.current, keys: favKeySet };
                  favImportInputRef.current?.click();
                },
                style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer' },
              }, '导入 JSON'),
              h('input', {
                ref: favImportInputRef,
                type: 'file',
                disabled: favoritesBlocked,
                accept: '.json,application/json',
                style: { display: 'none' },
                onChange: (e) => {
                  const picker = favPickerRef.current;
                  favPickerRef.current = null;
                  const file = e.target && e.target.files ? e.target.files[0] : null;
                  if (e.target) e.target.value = '';
                  if (!file) return;
                  if (favoritesBlocked || favoritesRef.current.issue) return warnFavoritesProtected();
                  if (pendingFavoriteRef.current) return warnPendingFavorite();
                  dropImportPreview();
                  if (picker && picker.epoch !== favReadEpoch.current) {
                    return showToast('收藏状态已变化，已取消导入，请重新选择文件', 'warn');
                  }
                  const atRead = loadFavoritesState(favoritesRef.current);
                  if (atRead.issue) {
                    replaceFavoritesRead(atRead);
                    return warnFavoritesProtected();
                  }
                  const prior = new Set([...(picker?.keys || []), ...favKeySet, ...favoriteKeys(atRead.items)]);
                  startTransfer({ kind: 'import', file, prior });
                },
              }),
              !favoritesBlocked && favorites.length > 0 && (confirmClearFav
                ? h('div', {
                    className: 'bt-p-favorite-confirm', role: 'group', 'aria-label': '确认清空收藏',
                    style: { display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8, maxWidth: '100%' },
                  },
                    h('span', { id: 'bt-clear-favorites-description', style: { flexBasis: '100%', fontSize: 13, color: C.text } },
                      '清空全部 ' + confirmClearFav.count + ' 条收藏？包含当前筛选之外的收藏。'),
                    h('button', {
                      type: 'button', onClick: cancelClearFavorites, ref: clearFavCancelRef, 'aria-describedby': 'bt-clear-favorites-description',
                      style: { padding: '7px 12px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.text, fontSize: 12, cursor: 'pointer' },
                    }, '取消'),
                    h('button', {
                      type: 'button', onClick: clearFavorites, 'aria-describedby': 'bt-clear-favorites-description',
                      style: { padding: '7px 12px', borderRadius: 7, border: '1px solid ' + C.err, background: C.err, color: HOST_COLORS.onBrand, fontSize: 12, cursor: 'pointer' },
                    }, '确认清空？'))
                : h('button', {
                    type: 'button', onClick: askClearFavorites, ref: clearFavButtonRef,
                    style: { padding: '5px 10px', borderRadius: 7, border: '1px solid ' + C.borderStrong, background: C.layer, color: C.errText, fontSize: 12, cursor: 'pointer' },
                  }, '清空收藏'))
            )
          ),
          // 收藏排序：复用搜索面板的 chip 样式，窄侧栏自动换行不挤出容器；只在有收藏时出现。
          favorites.length > 0 && h('div', {
            role: 'group',
            'aria-label': '收藏排序',
            style: { display: 'flex', flexWrap: 'wrap', gap: 5, alignItems: 'center', marginBottom: 10 },
          },
            h('span', { style: { fontSize: 11.5, color: C.muted } }, '排序：'),
            FAV_SORT_OPTIONS.map(([v, label]) => chip(label, favSort === v, () => {
              if (favSort !== v) {
                setFavSort(v);
                setFavVisibleLimit(FAV_PAGE_SIZE);
              }
              // 会话内排序已经生效；持久化失败必须明确提示，不能静默假装已保存。
              if (!saveStr('bt-fav-sort', v)) {
                showToast('保存排序偏好失败：本地存储不可用或空间已满', 'error');
              }
            }, { key: 'fav-sort-' + v, compact: true, title: '收藏排序：' + label }))
          ),
          !favoritesBlocked && favorites.length === 0 && h('div', { className: 'bt-p-empty' },
            h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, '☆'),
            h('div', { className: 'bt-p-empty-title' }, '暂无收藏'),
            h('div', { className: 'bt-p-empty-desc' }, '点击结果卡片上的 ☆ 收藏资源。')
          ),
          favorites.length > 0 && sortedFavorites.length === 0 && h('div', { className: 'bt-p-empty' },
            h('span', { className: 'bt-p-empty-icon', 'aria-hidden': 'true' }, '⌕'),
            h('div', { className: 'bt-p-empty-title' }, '没有匹配的收藏条目。'),
            h('div', { className: 'bt-p-empty-desc' }, '换个筛选关键词，或清空收藏筛选试试。')
          ),
          renderItems('fav', renderedFavorites.map((r, i) => renderItem(r, renderedFavoriteKeys[i], {
            selectable: false,
            compact: viewMode === 'compact',
            grid: pageLayouts.fav.mode === 'grid',
            hlTokens: favHighlightTokens,
            offscreenSkip: true,
          }))),
          // 收藏数量较多时按批显示：初始一批，点「显示更多」每次追加 FAV_PAGE_SIZE 条，全部显示后按钮消失。
          sortedFavorites.length > 0 && h('div', {
            style: {
              display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 8,
              marginTop: 10, paddingTop: 8, borderTop: '1px solid ' + C.border,
            },
          },
            h('span', { style: { fontSize: 12, color: C.muted } }, '已显示 ' + renderedFavorites.length + ' / ' + sortedFavorites.length + ' 条'),
            favoritesRemaining > 0 && h('button', {
              type: 'button',
              className: 'bt-p-btn',
              onClick: () => {
                const nextLimit = renderedFavorites.length + FAV_PAGE_SIZE;
                const willUnmount = nextLimit >= sortedFavorites.length;
                setFavVisibleLimit(nextLimit);
                // 这一批显示完按钮就会卸载：先把焦点交给收藏面板，避免键盘/读屏用户掉到 body。
                if (willUnmount) {
                  const panel = favoritesPanelRef.current;
                  if (panel && typeof panel.focus === 'function') {
                    try { panel.focus({ preventScroll: true }); } catch (e) { try { panel.focus(); } catch (e2) { /* 忽略 */ } }
                  }
                }
              },
              title: '再显示 ' + Math.min(FAV_PAGE_SIZE, favoritesRemaining) + ' 条收藏',
              style: {
                padding: '6px 14px', borderRadius: 8, border: '1px solid ' + C.borderStrong,
                background: C.layer2, color: C.text, fontSize: 12, cursor: 'pointer',
              },
            }, '显示更多（还有 ' + favoritesRemaining + ' 条）')
          )
        ),

        // 返回顶部悬浮按钮（滚动超过 360px 时显示）
        showBackTop && h('button', {
          type: 'button',
          className: 'bt-p-btn bt-p-top',
          onClick: scrollToTop,
          title: '返回顶部',
          'aria-label': '返回顶部',
          style: {
            padding: '6px 12px', borderRadius: 999, fontSize: 12, fontWeight: 500,
            cursor: 'pointer',
          },
        }, '↑ 顶部'),
        pendingFavorite && h('div', {
          className: 'bt-p-fav-retry', role: 'group', 'aria-label': '收藏未保存',
        },
          h('div', { id: 'bt-fav-failed-summary' },
            h('strong', null, '收藏未保存 · ' + pendingFavorite.reason),
            h('bdi', { title: pendingFavorite.summary }, pendingFavorite.summary)
          ),
          h('div', null,
            h('button', {
              type: 'button', ref: retryFavoriteRef, 'aria-describedby': 'bt-fav-failed-summary',
              onClick: () => favoriteLock(() => commitFavorite(pendingFavorite, true)),
            }, '重试保存'),
            h('button', {
              type: 'button', 'aria-describedby': 'bt-fav-failed-summary',
              onClick: () => discardFavorite(pendingFavorite),
            }, '放弃')
          )
        )
      );
    }

    // 侧栏面板由两处注册组成：panellist 放图标（props: size/active），main 放面板本体（按 key 对应）。
    // The sidebar slot renders independently of the package artwork and the main panel.
    // Use local 64 px copies so switching DSH's theme never needs a request.
    const sidebarIconLight = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAIAAAAlC+aJAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAAFiUAABYlAUlSJPAAAAULSURBVGhD7ZrrT9tWGMb7R60JNDcusUM3jUbdPk5ik1Yo/0Mc4hDbaQuhYze0Eb5OZUwFiUu0L51aqQNtKyABI906scFCW61d4/e1Q5zEnk4MaWRBJtA5g2g8siLn2B+e3znnOe+xkwtWk+uCs6HZdA5w2joHOG2dA5y2zgEaqlwxyxXT2UpVbAHWd4z1HcPZSlVsASYX975e3HO2UhVbgMR0QZ4pOFupii1AX1q7PoHOVqpiCKAXK+EUdA9Dwag4r9ETQ4DsbtknQiAOvzwtOa/RE0OAzKrhFsAVgbnlovMaPTEEuDVbcAtwMaIOzenOa/TEEKB3XPPEwBODfpJjVuWMFcDzfPnNG9CewPYEdiXh2auy8w5KYgVwb6PoEiAoY1BGt6A+2GRVj1kAkNnycabgiuwDuCLwybesyhkLAKtimh+MoV8k7oMy+kTo+RxNk0kMmACs75S8MeCkfYBOiTBkc0yqARMAeVpvEYCruj+IAcozTBZT+gDLW4YvpnZWu5+Tka9+dkp4aQCWt+hHmTLA9ovy1RT4RZWTSYJt9/YgeGN4NYV/vqS8ntIE+PE3IzyMngGVV4h77uCwMXgFLw1gOAVLT2iOAwUA0zRXfy/FvtH9cfDHiVHbfS0AvIyh6gmnoFckgZam9eUto0JjXToxgPn0VeX+pjGyUOgZw0Ac3AJ0SsRrfd/Xx8CGsfPgFtATg/fHtNFM4buN4rP8yefVMQC0YiWbK82vGCPzhd5xrSsJrVGy2fSKyEmkj2u+693Xf60dNoZPJDXOLcBbN6E/rQ3N6gsrxexuGfeO8fzQCMAom2vbpcnFojRd6J/Qwin0x9EdRbdATLcnDjpYgZACvAJ8Nbj1LuszcOjBK+RoT5A9n1sAt6B6RbgyjP1pbfCuPrm4t7ZtGKVGM+3fAb56SACufam9PYRtCXQJ6BLAF8cOSSMmFI2YSIJtpeb1YAki1YB/zQD2eUgmwJyyf3NHAj0xvCiASyAPQN3D0JdGaVq/870N0GhAGgE4hHtmNlea+ak4PEcGJKRg6wC2RNEf14LVmNoMoSpGzXEtxGSIFCAnBAM4GQJxMphuQb18A/sntJuz+uyj4mOKU6ihzNzL8v2fjdsL+nufYiCOrVEMyhpfHZCQ7fhgNPa/EgAMKRonYYsAvli+5zMYzej3Noq7f5dP/MBwYoDXKlfIMjowpXlFaItjFwEAMkmq3VzX9yQqPhG8MVWa1le2jHLlGD19lCgA1PTDE+OdEVLIupJqKKnyirpPoiCXhJCC3gH13dvq0q9nrJDV64+/SuEUtA0Cr6i8rIZkUpXtYPhEvDKs5s7yVsLWyhbZSwcl4GWbAUKyGpTI5Hl0ZjdzjocVcUpvFYhvAiARBpcAibtNsp22LGtjpxSIA0esEwayFRVhbZt+97MCME2zZwwCIhkETlE9Inz4Bas3K0wALMv6KFNoEZBEWVHfiORHM0zmD0OAh1nDE1XtotsahQebrN4usgJ4nq9cTkIwgR2DZLP5AijUrEPFCsCyzOtpzV99tdg7DowCwBTAGlkouIS8S4DUPKsAsAWYWy66InmXoGZWWQWALcDj3VL7oOqLqdnc4RWAyrs6hgB60ey+pYab9ycmy7KujUNfGpytVMUWQJ7RpBnN2UpVbAHuLBamlprhh+6j4ri2bayz2cPVRAfgKDX9nz3+A/2fAI6Y56esYwCcTZ0DnLbOAU5bTQ/wD6VB8FcWVPdRAAAAAElFTkSuQmCC';
    const sidebarIconDark = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAIAAAAlC+aJAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAAFiUAABYlAUlSJPAAAATbSURBVGhD7ZpZTxtXFIAzY7CLNwqFFHvsyeJhmTuL7bQxKEStuqgNkAST16pFYmlBIpViEHgBjzceqi4oyUvVQPkpbQFVlVD7C9rQ8BLaKjbgFC80nmpsB5JLvEDBHqvz6T6M7zlz5p4759wzd8anTklISEhISEjkAEFlKFoF9+YAQRC4q+yosNdV+gtwbwVxumOs0TYK91YQuP2e8frXcG8FQQwvEwPfwb0lA8qqPEn2QhEqV4OJddJxH62ugWVp/qP9E6dGZ2W4GD3z+KVXGVhWEdRb+9kQzwb5OvYDWFYRYFfvsCGeCfL6rjlYVhYOG4jE8ArjS9K+XdPgD7CsEIe91vEj1xpo51/0dBRMR8nJjWqNDtYQObVkrzmYotybwLXJ+FPa1quwhsjBur4yh3jgigBXhA3y+vc+gzXEDIKgLaOrDJfIOEBzieaPf4SVSk/xiaUyXGR9ceDZJF0R0hUB7k3Gu6PUWSG1PAaLr3EnAm5fYAPZ+CFdYeCKMAHe2PsNrCdO1GffYLk4cG8Jo3eGSafgBnBvMVxMhXfC2mJDUU+QjjXaGweucDZ+0m4AV5jm4m23flPUnYPPKRkFA1FjerfNsUb7/wHCiDPxk42i9MEj2r/beutX9bm34DPLC4KgKrzT0LfIcHFaWHnSc+/MDPq5Rroe0VyC9saM9gUVfglBUNhWKZFrDdq26/orXxIjqzSXYAI85dnKzH3GAWj02eYMC/kQ5GluhxhZ1b//hbb1WrXWAFs/CWRyTU2Tpc7ykb77jmlwCUxtsMEn7CxP++JAqLjZcM9mbYEWBu4I7Y2zQZ7xp8DkQ2JgCeu+XWf5sKbJIpOr4WsfDVQmV2K2hvYxo32eGFomx9cZ7445yJtDPOtP0DNRyhMB7v2Z3svawzV3hJ7ZZn1JS0iwTHtjYPyBaXDJ2HuvoX1MiV1EZHJ4ZEWCVimUBltjx03cPt8yvEJNrLPemDXjgC9JTUeBKzvxR26UO0J5IvRMlPHvsmkHGG8cTKwTQ8u4fb6h46YSs6EyeaHlozhkCo1SZ6239ht67hJDK9TUH2wgPWdcYi+Eim+UUBmSwqADPDX1Z/PQiqHnbr2lX6mzyhQa+NongbwWf5m0Y11zLaM/M14hidPFK0fu7jUhibeF0OeSzSO/YF1ztW298lojbL2UIKhMfeYyfmOREZbIxF4RONhIZ5jmkgyXwPsW1XhnmZfRg2hM75CO+7Rvv5BBc8/4n5CONc35t+EzT4iCpfcginoTGP898yjxvANhIVXG1xR15+FzXsQRLn1saM6+aebi6b3YvgOUZ5v1JdRnLsPa4gTv+9YcSD17E9ggb7QvwHqiRWWwsembkK1rwooZV+pfg/XEw4ENlLClTD/YCQ7QXLL5k5+eVXiqlnPblUdUIrArn5tnn27qQ7yusjb1wmuVtmtsKAXcggNMIKVt6YY1RI5ci1FTG5QnCjyPweTDanUTrCF+iMGl7KvFge9hWdnJk2R7x4ae28Jz62zOl7t5UjOPqHS8Yu03Byv59bpSf4H1xuiZvyv1A4dMoSEnHpCONbRaCcvERq6QJYZXiv/Il8tIOcFvLBh7K/kz6+lLnza2V/KHbrXBpsJE/AxXEAStQor+s8fxU0y1Oviz+Fws3kjxNiUkJCQk/mf8C2KjYYtoh7bnAAAAAElFTkSuQmCC';
    function BtSearchIcon({ size = 18, active = false }) {
      const side = Math.round(size * 0.92);
      const artwork = { alt: '', draggable: false, width: side, height: side };
      return h('span', {
        'aria-hidden': true,
        style: {
          display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
          width: size, height: size, lineHeight: 1, opacity: active ? 1 : 0.85,
        },
      },
        h('style', null, `
          .bt-sidebar-night { display: none; }
          body[data-ds-dark-theme] .bt-sidebar-day { display: none; }
          body[data-ds-dark-theme] .bt-sidebar-night { display: block; }
          @media (prefers-color-scheme: dark) {
            html:not([data-ds-theme-source]) .bt-sidebar-day { display: none; }
            html:not([data-ds-theme-source]) .bt-sidebar-night { display: block; }
          }
        `),
        h('img', { ...artwork, className: 'bt-sidebar-day', src: sidebarIconLight }),
        h('img', { ...artwork, className: 'bt-sidebar-night', src: sidebarIconDark })
      );
    }

    const PANEL_ID = 'bt-search';

    return {
      inject: ['slots'],
      apply(ctx) {
        ctx.slots.inject('sidebar.panellist', () => ctx.slots.register({
          name: 'sidebar.panellist', id: PANEL_ID, order: 5, label: 'BT搜索',
        }, BtSearchIcon));
        ctx.slots.inject('main', () => ctx.slots.register({
          name: 'main', key: PANEL_ID,
        }, BtSearchPanel));
      },
      // 供测试只读访问的元数据（不影响运行时行为）。
      SOURCE_LABEL,
      SOURCE_META,
      __test: {
        TYPES, QUICK_FILTERS, cleanPeerCount, cleanPeerFields, mergeByHash, sortList,
        formatResultsForExport, exportFileStamp, resultSourceTag, clmSiteSortOf,
        detectFileType, normalizeTitle, mapAnimeGarden, magnetFromHash,
        resourceIdentity, itemKey, magnetForItem, retryItems, formatForAiPrompt,
        HEALTH_REQUEST_TIMEOUT_MS,
      },
    };
  },
});
