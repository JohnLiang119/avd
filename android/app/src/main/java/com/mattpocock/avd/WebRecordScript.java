package com.mattpocock.avd;

/**
 * 注入網頁的腳本（錄網頁影片，design.md D9）：找出頁面上最大的 {@code <video>}，把它撐滿畫面，
 * 並把「找到影片、開始播放、播完、播放被拒」回報給原生端（經 {@code AvdRec} 橋接）。
 *
 * 播完的判斷要小心：優酷等網站的前貼廣告與正片共用同一個 video 元素，廣告播完也會觸發 ended。
 * 所以 ended 後等 4 秒，期間若又有 playing／loadedmetadata／seeking 就取消（正片接著開始），
 * 只有真的停在結尾才回報 ended。
 */
final class WebRecordScript {

    private WebRecordScript() {}

    static final String SOURCE = "(function(){"
            + "if(window.__avdRec){return;}window.__avdRec=true;"
            + "var bound=null,endTimer=null,started=false;"
            + "function send(t,x){try{AvdRec.onEvent(t,JSON.stringify(x||{}));}catch(e){}}"
            + "function pick(){var vs=[].slice.call(document.querySelectorAll('video'));var best=null,area=0;"
            + "vs.forEach(function(v){var r=v.getBoundingClientRect();var a=r.width*r.height;if(a>area){area=a;best=v;}});"
            + "return best||vs[0]||null;}"
            + "function fit(v){var s=document.getElementById('__avdfit');"
            + "if(!s){s=document.createElement('style');s.id='__avdfit';"
            + "s.textContent='video.__avdv{position:fixed!important;left:0!important;top:0!important;"
            + "width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important;"
            + "object-fit:contain!important;transform:none!important;}"
            + "html,body{overflow:hidden!important;background:#000!important;}';document.head.appendChild(s);}"
            + "v.classList.add('__avdv');v.controls=false;}"
            + "function dur(v){return isFinite(v.duration)?v.duration:0;}"
            + "var seeked=false;"
            + "function seekStart(v){var st=window.__avdStart||0;if(seeked||st<=0){return;}"
            + "if(v.readyState>=1&&dur(v)>st+3){try{v.currentTime=st;seeked=true;send('seeked',{sec:st});}catch(e){}}}"
            + "function bind(v){if(bound===v){return;}bound=v;fit(v);"
            + "v.addEventListener('ended',function(){clearTimeout(endTimer);"
            + "endTimer=setTimeout(function(){if(v===bound&&(v.ended||(dur(v)>0&&v.currentTime>=dur(v)-0.5&&v.paused))){"
            + "send('ended',{});}},4000);});"
            + "['playing','loadedmetadata','seeking'].forEach(function(n){v.addEventListener(n,function(){"
            + "clearTimeout(endTimer);if(n==='loadedmetadata'){seekStart(v);}"
            + "if(n==='playing'){started=true;send('playing',{duration:dur(v)});}});});"
            + "send('ready',{duration:dur(v)});}"
            + "var tries=0,PLAYBTN=/^(\\u70b9\\u51fb|\\u9ede\\u64ca)?(\\u8bd5\\u770b|\\u8a66\\u770b|\\u64ad\\u653e|\\u7acb\\u5373\\u64ad\\u653e|\\u5f00\\u59cb\\u64ad\\u653e|\\u958b\\u59cb\\u64ad\\u653e|\\u7ee7\\u7eed\\u64ad\\u653e|\\u7e7c\\u7e8c\\u64ad\\u653e)$/;"
            + "function visible(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}"
            + "var BAD=/\\u514d\\u5e7f\\u544a|\\u514d\\u5ee3\\u544a|\\u5168\\u7247|\\u4f1a\\u5458|\\u6703\\u54e1|\\u4e0b\\u8f7d|\\u4e0b\\u8f09|\\u767b\\u5f55|\\u767b\\u9304/;"
            + "var TRIAL=/\\u8bd5\\u770b|\\u8a66\\u770b/;"
            + "function findPlayBtn(){var els=document.querySelectorAll('button,a,div,span,p,[role=button]');"
            + "for(var i=0;i<els.length;i++){var e=els[i];var t=(e.textContent||'').replace(/\\s+/g,'');"
            + "if(t.length>0&&t.length<=10&&!BAD.test(t)&&(PLAYBTN.test(t)||TRIAL.test(t))&&visible(e)){return e;}}return null;}"
            + "function tapPlayBtn(){if(started||tries>=8){return;}var b=findPlayBtn();if(!b){return;}tries++;"
            + "var label=(b.textContent||'').trim();"
            + "try{if(tries%2===1){var r=b.getBoundingClientRect();"
            + "send('tapAt',{x:(r.left+r.width/2)/window.innerWidth,y:(r.top+r.height/2)/window.innerHeight,label:label});}"
            + "else{['touchstart','touchend'].forEach(function(n){try{b.dispatchEvent(new Event(n,{bubbles:true,cancelable:true}));}catch(e){}});"
            + "b.click();send('clicked',{label:label});}}catch(e){}}"
            + "setInterval(tapPlayBtn,1500);"
            + "function clearCover(){var v=bound;if(!started||!v){return;}"
            + "for(var k=0;k<8;k++){var hit=null;"
            + "for(var gx=1;gx<=4&&!hit;gx++){for(var gy=1;gy<=4&&!hit;gy++){"
            + "var e=document.elementFromPoint(window.innerWidth*gx/5,window.innerHeight*gy/5);"
            + "if(e&&e!==v&&!e.contains(v)&&e!==document.body&&e!==document.documentElement){hit=e;}}}"
            + "if(!hit){break;}hit.style.setProperty('visibility','hidden','important');"
            + "hit.style.setProperty('pointer-events','none','important');}}"
            + "setInterval(clearCover,700);"
            + "window.__avdPlay=function(){var v=bound||pick();if(!v){return false;}seekStart(v);"
            + "if(!v.paused&&!v.ended&&v.readyState>=2){started=true;send('playing',{duration:dur(v)});return true;}"
            + "try{v.muted=false;v.volume=1;var p=v.play();"
            + "if(p&&p.catch){p.catch(function(e){send('playError',{msg:String(e)});});}}"
            + "catch(e){send('playError',{msg:String(e)});}return true;};"
            + "setInterval(function(){var v=pick();if(v&&v!==bound&&(!bound||!v.paused)){bind(v);}},500);"
            + "})();";
}
