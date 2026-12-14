const meow = new Audio("/meow.mp3");
meow.preload = "auto";
document.getElementById("cat").onclick = () => { meow.currentTime = 0; meow.play().catch(() => {}); };
