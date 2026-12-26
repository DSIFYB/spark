const board=document.getElementById('board'), info=document.getElementById('info');
let round=newRound(),pending;
function render(){
    info.textContent=(round.matched.length===8?'Победа!':'Пары '+round.matched.length/2+' из 4')+' · Ходы '+round.moves;
    Array.from(board.children).forEach((b,i)=>{
        const done=round.matched.includes(i),visible=done||round.open.includes(i);
        b.textContent=visible?round.cards[i]:'?';
        b.className=done?'matched':visible?'open':'';
        b.disabled=done;
        b.setAttribute('aria-label','Карта '+(i+1)+(visible?' '+b.textContent:''));
    });
}
round.cards.forEach((_,i)=>{
    const b=document.createElement('button');
    b.onclick=()=>{
        if(round.open.length===2)return;
        flip(round,i);
        render();
        if(round.open.length===2)pending=setTimeout(()=>{round.open=[];render()},750);
    };
    board.append(b);
});
document.getElementById('restart').onclick=()=>{
    clearTimeout(pending);
    round=newRound();
    render();
};
render();
