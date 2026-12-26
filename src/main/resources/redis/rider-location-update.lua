local expected = {'zset', 'zset', 'hash'}
for i = 1, 3 do
    local kind = redis.call('TYPE', KEYS[i]).ok
    if kind ~= 'none' and kind ~= expected[i] then
        return redis.error_reply('Unexpected rider location key type')
    end
end

local clock = redis.call('TIME')
local now = tonumber(clock[1]) * 1000 + math.floor(tonumber(clock[2]) / 1000)
local nowText = string.format('%.0f', now)
local cutoff = now - tonumber(ARGV[5])
local recorded = nowText
if ARGV[4] ~= '' then
    local supplied = tonumber(ARGV[4])
    if not supplied or supplied < cutoff or supplied > now + tonumber(ARGV[6]) then
        return {'INVALID_TIME'}
    end
    recorded = ARGV[4]
end

local previous = redis.call('HGET', KEYS[3], ARGV[1])
if previous and ARGV[4] ~= '' then
    local lat, lng, observed, seen = string.match(previous, '^([^|]+)|([^|]+)|([^|]+)|([^|]+)$')
    if not seen then
        return redis.error_reply('Malformed rider location value')
    end
    if tonumber(recorded) < tonumber(observed) then
        return {'STALE'}
    end
    if tonumber(recorded) == tonumber(observed) then
        if tonumber(seen) <= cutoff then
            return {'STALE'}
        end
        if lat ~= ARGV[2] or lng ~= ARGV[3] then
            return {'CONFLICT'}
        end
        return {'DUPLICATE', lat, lng, observed, seen}
    end
end

-- Longitude comes before latitude in Redis GEO commands.
redis.call('GEOADD', KEYS[1], ARGV[3], ARGV[2], ARGV[1])
redis.call('HSET', KEYS[3], ARGV[1], ARGV[2] .. '|' .. ARGV[3] .. '|' .. recorded .. '|' .. nowText)
redis.call('ZADD', KEYS[2], nowText, ARGV[1])
return {'STORED', ARGV[2], ARGV[3], recorded, nowText}
