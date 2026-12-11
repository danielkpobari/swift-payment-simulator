-- =====================
-- FX Rates (mid-market; drift via SimulationJobs, mean-reverting to these values)
-- =====================
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('NGN_USD', 0.00065, 0.00065, NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('USD_GBP', 0.79,    0.79,    NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('USD_EUR', 0.92,    0.92,    NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('USD_NGN', 1538.0,  1538.0,  NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('EUR_GBP', 0.86,    0.86,    NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('GBP_EUR', 1.16,    1.16,    NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('EUR_USD', 1.087,   1.087,   NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('GBP_USD', 1.265,   1.265,   NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('NGN_GBP', 0.00051, 0.00051, NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('USD_USD', 1.00,    1.00,    NOW());
INSERT INTO fx_rates (currency_pair, rate, base_rate, last_updated) VALUES ('NGN_NGN', 1.00,    1.00,    NOW());

-- =====================
-- Liquidity Pools (treasury reserves used to top up nostro accounts)
-- =====================
INSERT INTO liquidity_pool (currency, available_balance) VALUES ('USD', 5000000.00);
INSERT INTO liquidity_pool (currency, available_balance) VALUES ('GBP', 3000000.00);
INSERT INTO liquidity_pool (currency, available_balance) VALUES ('EUR', 4000000.00);
INSERT INTO liquidity_pool (currency, available_balance) VALUES ('NGN', 2000000000.00);

-- =====================
-- Banks (SWIFT network nodes). BICs are 8 characters: bank(4) country(2) location(2).
-- =====================
INSERT INTO bank (bic, name, country, currency) VALUES ('GTBINGLA', 'Guaranty Trust Bank',       'Nigeria',        'NGN');
INSERT INTO bank (bic, name, country, currency) VALUES ('ZENITHNG', 'Zenith Bank',                'Nigeria',        'NGN');
INSERT INTO bank (bic, name, country, currency) VALUES ('FCMBNGLA', 'First City Monument Bank',   'Nigeria',        'NGN');
INSERT INTO bank (bic, name, country, currency) VALUES ('ABNGNGLA', 'Access Bank',                'Nigeria',        'NGN');
INSERT INTO bank (bic, name, country, currency) VALUES ('CITIUS33', 'Citibank N.A. (USD Hub)',    'United States',  'USD');
INSERT INTO bank (bic, name, country, currency) VALUES ('CHASUS33', 'JPMorgan Chase',             'United States',  'USD');
INSERT INTO bank (bic, name, country, currency) VALUES ('BARCGB22', 'Barclays Bank UK',           'United Kingdom', 'GBP');
INSERT INTO bank (bic, name, country, currency) VALUES ('HSBCGB2L', 'HSBC UK',                    'United Kingdom', 'GBP');
INSERT INTO bank (bic, name, country, currency) VALUES ('DEUTDEDB', 'Deutsche Bank',              'Germany',        'EUR');
INSERT INTO bank (bic, name, country, currency) VALUES ('BNPAFRPP', 'BNP Paribas',                'France',         'EUR');

-- =====================
-- Correspondent accounts: owner_bic holds money at correspondent_bic.
-- NOSTRO in the owner's books, VOSTRO in the correspondent's books (same row).
-- Each row is also a routing edge: "owner can pay correspondent in this currency".
-- target_balance is the level treasury tops the account back up to.
-- =====================
-- Nigerian banks: USD access via US hubs, plus GTBank's direct GBP line to Barclays
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'GTBINGLA', 'CITIUS33', 'USD', 2000000.00, 2000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'GTBINGLA', 'BARCGB22', 'GBP', 1000000.00, 1000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'ZENITHNG', 'CHASUS33', 'USD', 1500000.00, 1500000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'ZENITHNG', 'CITIUS33', 'USD',  750000.00,  750000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'FCMBNGLA', 'CITIUS33', 'USD', 1200000.00, 1200000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'FCMBNGLA', 'CHASUS33', 'USD',  800000.00,  800000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'ABNGNGLA', 'CITIUS33', 'USD', 1800000.00, 1800000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'ABNGNGLA', 'CHASUS33', 'USD', 1000000.00, 1000000.00, 'NOSTRO');

-- US hubs: GBP and EUR lines into Europe, USD lines to each other, NGN lines into Nigeria
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'BARCGB22', 'GBP', 3000000.00, 3000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'HSBCGB2L', 'GBP', 1500000.00, 1500000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'DEUTDEDB', 'EUR', 2500000.00, 2500000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'BNPAFRPP', 'EUR', 1200000.00, 1200000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'CHASUS33', 'USD', 5000000.00, 5000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'GTBINGLA', 'NGN', 500000000.00, 500000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CHASUS33', 'CITIUS33', 'USD', 5000000.00, 5000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CHASUS33', 'HSBCGB2L', 'GBP', 2000000.00, 2000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CHASUS33', 'BNPAFRPP', 'EUR', 1500000.00, 1500000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CHASUS33', 'ZENITHNG', 'NGN', 400000000.00, 400000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CITIUS33', 'FCMBNGLA', 'NGN', 300000000.00, 300000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'CHASUS33', 'ABNGNGLA', 'NGN', 350000000.00, 350000000.00, 'NOSTRO');

-- European banks: lines to each other and USD lines back to the US hubs
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'BARCGB22', 'BNPAFRPP', 'EUR', 1800000.00, 1800000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'BARCGB22', 'CITIUS33', 'USD', 1000000.00, 1000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'HSBCGB2L', 'DEUTDEDB', 'EUR', 1000000.00, 1000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'HSBCGB2L', 'CHASUS33', 'USD',  900000.00,  900000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'DEUTDEDB', 'CITIUS33', 'USD', 1000000.00, 1000000.00, 'NOSTRO');
INSERT INTO nostro_vostro_account (id, owner_bic, correspondent_bic, currency, balance, target_balance, account_type) VALUES (RANDOM_UUID(), 'BNPAFRPP', 'CHASUS33', 'USD',  800000.00,  800000.00, 'NOSTRO');
