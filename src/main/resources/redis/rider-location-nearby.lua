local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
local cutoff = now - tonumber(ARGV[4])
local candidates = redis.call('GEOSEARCH', KEYS[1], 'FROMLONLAT', ARGV[2], ARGV[1],
    'BYRADIUS', ARGV[3], 'm', 'ASC', 'WITHDIST')
local result = {}
for _, candidate in ipairs(candidates) do
    local member = candidate[1]
    local score = redis.call('ZSCORE', KEYS[2], member)
    local value = redis.call('HGET', KEYS[3], member)
    if score and value and tonumber(score) > cutoff then
        local lat, lng, observed, seen = string.match(value, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
        if seen and tonumber(seen) == tonumber(score) then
            table.insert(result, member)
            table.insert(result, candidate[2])
            table.insert(result, seen)
        end
    end
end
return result
