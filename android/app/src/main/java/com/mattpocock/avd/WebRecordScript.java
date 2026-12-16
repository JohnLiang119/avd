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
            + "var bound=null,endTimer=null;"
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
            + "function bind(v){if(bound===v){return;}bound=v;fit(v);"
            + "v.addEventListener('ended',function(){clearTimeout(endTimer);"
            + "endTimer=setTimeout(function(){if(v===bound&&(v.ended||(dur(v)>0&&v.currentTime>=dur(v)-0.5&&v.paused))){"
            + "send('ended',{});}},4000);});"
            + "['playing','loadedmetadata','seeking'].forEach(function(n){v.addEventListener(n,function(){"
            + "clearTimeout(endTimer);if(n==='playing'){send('playing',{duration:dur(v)});}});});"
            + "send('ready',{duration:dur(v)});}"
            + "window.__avdPlay=function(){var v=bound||pick();if(!v){return false;}"
            + "try{v.muted=false;v.volume=1;var p=v.play();"
            + "if(p&&p.catch){p.catch(function(e){send('playError',{msg:String(e)});});}}"
            + "catch(e){send('playError',{msg:String(e)});}return true;};"
            + "setInterval(function(){var v=pick();if(v&&v!==bound&&(!bound||!v.paused)){bind(v);}},500);"
            + "})();";
}
