function newRound() {
    const cards = ['✦','☾','♢','☀','✦','☾','♢','☀'];
    for(let i=cards.length-1;i>0;i--){
        const j=Math.floor(Math.random()*(i+1));
        [cards[i],cards[j]]=[cards[j],cards[i]];
    }
    return {cards,open:[],matched:[],moves:0};
}
function flip(round,i) {
    if(!Number.isInteger(i)||i<0||i>=round.cards.length||round.open.length===2||
       round.open.includes(i)||round.matched.includes(i))return;
    round.open.push(i);
    if(round.open.length===2){
        round.moves++;
        if(round.cards[round.open[0]]===round.cards[i]){
            round.matched.push(...round.open);
            round.open=[];
        }
    }
}
