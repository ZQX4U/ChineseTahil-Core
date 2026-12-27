HEADERS = src/common.h src/transaction.h src/block.h src/transaction_sign.h \
          src/chain.h src/json.h src/mempool.h src/p2p.h src/http.h \
          src/server.h src/miner.h src/pool.h src/sha256.h src/logo_png.h
chinesetahild: src/main.cpp $(HEADERS)
	g++ -O2 -std=c++17 -Wall -Wextra -o chinesetahild src/main.cpp -lcrypto -pthread
